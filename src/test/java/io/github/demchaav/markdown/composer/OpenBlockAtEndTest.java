package io.github.demchaav.markdown.composer;

import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.model.CodeBlockNode;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.HTML_INLINE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * A text with no {@code :::} custom block renders the same with custom blocks on as off, also when
 * its last block is still open at the end of the text: an unclosed code fence, an open HTML block
 * or comment, a footnote ending in an open indented fence. The custom-block pre-pass once parsed
 * such a text with one more, blank, line at its end, which an open block took in.
 */
class OpenBlockAtEndTest {

    private static final MarkdownTheme THEME = MarkdownTheme.builder(DefaultMarkdownTheme.light())
            .imageResolver(source -> Optional.empty())
            .build();
    private static final MarkdownComposer ON = MarkdownComposer.create(THEME);
    private static final MarkdownComposer OFF = MarkdownComposer.builder().theme(THEME).customBlocks(false).build();

    @ParameterizedTest
    @ValueSource(strings = {
            "Intro\n\n```\ncode\n",                        // unclosed ``` fence
            "Intro\n\n~~~java\nint x;\n  \n",              // unclosed ~~~ fence, a blank last line
            "Intro\n\n<div>\nopen html block",             // open HTML block, no final line end
            "Intro\n\n<details>\n<summary>s</summary>",    // open HTML block
            "Intro\n\n<!-- open comment\n",                // open HTML comment
            "Text[^1]\n\n[^1]: note\n    ```\n    code\n", // a footnote ending in an open indented fence
    })
    void anOpenBlockAtTheEndRendersAsWithCustomBlocksOff(String markdown) throws IOException {
        MarkdownComposer.Rendered on = ON.render(markdown);
        MarkdownComposer.Rendered off = OFF.render(markdown);

        assertThat(on.document()).isEqualTo(off.document());
        assertThat(on.diagnostics()).isEqualTo(off.diagnostics());
        assertThat(pdfText(on.toPdfBytes())).isEqualTo(pdfText(off.toPdfBytes()));
        assertThat(docxText(on.toDocxBytes())).isEqualTo(docxText(off.toDocxBytes()));
    }

    @Test
    void anUnclosedFenceHasNoEmptyLastCodeLine() {
        assertThat(ON.render("```\nfirst\nlast\n").document().blocks())
                .containsExactly(new CodeBlockNode("", "first\nlast"));
    }

    @Test
    void anOpenHtmlBlockIsReportedWithoutTheBlankLine() {
        assertThat(unsupported(ON.render("Intro\n\n<!-- open comment\n").diagnostics()))
                .extracting(UnsupportedContent::raw).containsExactly("<!-- open comment\n");
    }

    @Test
    void theWholeTextTreeGivesTheFootnoteLines() {
        // the body and the footnote definitions of a text with no custom block name their own lines
        String markdown = "Body <b>x</b>[^n]\n\n\n[^n]: Note <i>y</i>\n";

        assertThat(unsupported(ON.render(markdown).diagnostics()))
                .extracting(UnsupportedContent::raw, UnsupportedContent::line)
                .containsExactly(tuple("<b>", OptionalInt.of(1)), tuple("</b>", OptionalInt.of(1)),
                        tuple("<i>", OptionalInt.of(4)), tuple("</i>", OptionalInt.of(4)));
        assertThat(ON.render(markdown).diagnostics()).isEqualTo(OFF.render(markdown).diagnostics());
    }

    @Test
    void eachRenderReadsItsOwnText() {
        // a composer keeps no tree of an earlier render: the second text's places are its own
        String first = "First <u>a</u>[^1]\n\n[^1]: one <i>b</i>\n";
        String second = "\n\n\nSecond <b>c</b>[^2]\n\n\n\n[^2]: two <s>d</s>\n";

        ON.render(first).diagnostics();
        List<UnsupportedContent> found = unsupported(ON.render(second).diagnostics());

        assertThat(found).extracting(UnsupportedContent::kind, UnsupportedContent::raw, UnsupportedContent::line)
                .containsExactly(tuple(HTML_INLINE, "<b>", OptionalInt.of(4)), tuple(HTML_INLINE, "</b>", OptionalInt.of(4)),
                        tuple(HTML_INLINE, "<s>", OptionalInt.of(8)), tuple(HTML_INLINE, "</s>", OptionalInt.of(8)));
        assertThat(unsupported(ON.render(first).diagnostics())).extracting(UnsupportedContent::raw)
                .containsExactly("<u>", "</u>", "<i>", "</i>");
    }

    private static List<UnsupportedContent> unsupported(List<MarkdownDiagnostic> diagnostics) {
        return diagnostics.stream().filter(UnsupportedContent.class::isInstance)
                .map(UnsupportedContent.class::cast).toList();
    }

    private static String pdfText(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static String docxText(byte[] docx) throws IOException {
        try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(docx));
             XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
            return extractor.getText();
        }
    }
}
