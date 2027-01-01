package io.github.demchaav.markdown.diagnostics;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.OptionalInt;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.FORMULA;
import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.HTML_INLINE;
import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.UNCITED_FOOTNOTE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A footnote definition no reference in the text cites is left out of every output, as GitHub
 * leaves it out, and reported as {@link UnsupportedKind#UNCITED_FOOTNOTE}: the definition as
 * written, with the line it starts on, after every other unsupported place. Strict mode refuses
 * it. A definition the output shows, however it is cited, is not reported.
 */
class UncitedFootnoteTest {

    private static final MarkdownTheme LIGHT = DefaultMarkdownTheme.light();
    private static final MarkdownComposer NORMAL = MarkdownComposer.create(LIGHT);
    private static final MarkdownComposer STRICT = MarkdownComposer.builder().theme(LIGHT).strictMode(true).build();
    private static final MarkdownComposer NO_CUSTOM_BLOCKS =
            MarkdownComposer.builder().theme(LIGHT).customBlocks(false).build();

    // ------------------------------------------------------------ reported

    @Test
    void anUncitedNoteIsReportedWithItsLineAndLeftOutOfTheOutput() throws IOException {
        String markdown = "Body.\n\n[^a]: plain uncited\n";
        MarkdownComposer.Rendered rendered = NORMAL.render(markdown);

        assertThat(rendered.diagnostics()).containsExactly(uncited("[^a]: plain uncited", 3));
        assertThat(rendered.diagnostics().get(0).message())
                .isEqualTo("line 3: footnote definition not used, not shown: \"[^a]: plain uncited\"");
        assertThat(pdfText(rendered.toPdfBytes())).doesNotContain("plain uncited").doesNotContain("Notes");
        assertThat(docxXml(rendered.toDocxBytes())).doesNotContain("plain uncited");
    }

    @Test
    void theOutputIsTheSameAsWithoutTheDefinition() throws IOException {
        String with = "Body [^x].\n\n[^u]: lost note\n\n[^x]: kept note\n";
        String without = "Body [^x].\n\n[^x]: kept note\n";

        assertThat(pdfText(NORMAL.render(with).toPdfBytes())).isEqualTo(pdfText(NORMAL.render(without).toPdfBytes()));
        assertThat(docxXml(NORMAL.render(with).toDocxBytes())).isEqualTo(docxXml(NORMAL.render(without).toDocxBytes()));
    }

    @Test
    void aNoteOfSeveralLinesIsReportedWholeOnTheLineItStartsOn() {
        String markdown = "Body [^x].\n\n[^x]: cited\n\n[^u]: uncited\n    second line\n\n    second paragraph\n";

        assertThat(unsupported(markdown)).containsExactly(
                uncited("[^u]: uncited\n    second line\n\n    second paragraph", 5));
    }

    @Test
    void aNoteCitedOnlyByAnUncitedNoteIsShownSoOnlyTheUncitedOneIsReported() throws IOException {
        // the numbering counts the citation in A's text, so B gets [1] and is shown; A is lost
        String markdown = "Body.\n\n[^a]: A cites [^b]\n\n[^b]: B cited only by A\n";
        MarkdownComposer.Rendered rendered = NORMAL.render(markdown);

        assertThat(unsupportedOf(rendered.diagnostics())).containsExactly(uncited("[^a]: A cites [^b]", 3));
        assertThat(pdfText(rendered.toPdfBytes())).contains("B cited only by A").doesNotContain("A cites");
    }

    @Test
    void duplicateUncitedDefinitionsAreEachReported() {
        // flexmark keeps both definitions of a label; uncited, the output shows neither
        assertThat(unsupported("Body.\n\n[^a]: unused first\n\n[^a]: unused second\n")).containsExactly(
                uncited("[^a]: unused first", 3),
                uncited("[^a]: unused second", 5));
    }

    @Test
    void aDefinitionInsideAQuoteOrAListItemIsReported() {
        assertThat(unsupported("> quote\n>\n> [^q]: in quote uncited\n"))
                .containsExactly(uncited("[^q]: in quote uncited", 3));
        assertThat(unsupported("- item\n\n  [^l]: in list uncited\n"))
                .containsExactly(uncited("[^l]: in list uncited", 3));
    }

    @Test
    void aDefinitionInsideACustomBlockIsReportedWithItsLine() {
        String markdown = "::: note\n[^c]: inside the block\n:::\n\nBody.\n";

        // the definition ends at the fence, as the block's body is read
        assertThat(unsupported(markdown)).containsExactly(uncited("[^c]: inside the block", 2));
        // without custom blocks ":::" is text, which the definition runs on over
        assertThat(unsupportedOf(NO_CUSTOM_BLOCKS.render(markdown).diagnostics()))
                .containsExactly(uncited("[^c]: inside the block\n:::", 2));
        // a block further down: the segment's own first line is added
        assertThat(unsupported("Intro.\n\n::: note\ntext\n\n[^d]: deeper\n:::\n"))
                .containsExactly(uncited("[^d]: deeper", 6));
    }

    @Test
    void notesAroundAndInsideCustomBlocksComeInSourceOrder() {
        assertThat(unsupported("Body.\n\n[^a]: first\n\n::: note\n[^b]: second\n:::\n\n[^c]: third\n"))
                .extracting(d -> d.line().getAsInt())
                .containsExactly(3, 6, 9);
    }

    @Test
    void aDefinitionNestedInAnUncitedOneIsPartOfItsReport() {
        // flexmark reads the indented definition as part of the outer one: one report holds both
        assertThat(unsupported("Body.\n\n[^a]: outer\n\n    [^b]: inner\n"))
                .containsExactly(uncited("[^a]: outer\n\n    [^b]: inner", 3));
    }

    @Test
    void aDefinitionNestedInACitedOneIsReportedOnItsOwn() {
        assertThat(unsupported("Body [^a].\n\n[^a]: outer\n\n    [^b]: inner\n"))
                .containsExactly(uncited("[^b]: inner", 5));
    }

    @Test
    void aDefinitionTheBodyReadsAsCodeIsShownSoNotReported() throws IOException {
        // in a list item's ::: block the line is indented code to the block's body, which shows it
        String markdown = "- item\n  ::: note\n    [^c]: shown as code\n  :::\n";
        MarkdownComposer.Rendered rendered = NORMAL.render(markdown);

        assertThat(unsupportedOf(rendered.diagnostics())).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).contains("[^c]: shown as code");
    }

    @Test
    void aDefinitionInACustomBlockAfterAnOpenHtmlBlockIsReported() throws IOException {
        // the whole text reads it as part of the HTML block; the block's body reads a definition,
        // which no output shows
        String markdown = "<div>\n::: note\n[^c]: lost in a block\n:::\n";
        MarkdownComposer.Rendered rendered = NORMAL.render(markdown);

        assertThat(unsupportedOf(rendered.diagnostics())).containsExactly(
                place(UnsupportedKind.HTML_BLOCK, "<div>\n", 1),
                uncited("[^c]: lost in a block", 3));
        assertThat(pdfText(rendered.toPdfBytes())).doesNotContain("lost in a block");
    }

    @Test
    void uncitedNotesComeAfterEveryOtherPlaceInSourceOrder() {
        // the body's HTML, then the cited note's formula (rendered last), then the uncited note,
        // though it stands on an earlier line than the cited one
        String markdown = "Body [^x] <u>a</u>.\n\n[^u]: lost\n\n[^x]: has $f$\n";

        assertThat(unsupported(markdown)).containsExactly(
                place(HTML_INLINE, "<u>", 1),
                place(HTML_INLINE, "</u>", 1),
                place(FORMULA, "$f$", 5),
                uncited("[^u]: lost", 3));
    }

    @Test
    void windowsLineEndsGiveTheSameLines() {
        String markdown = "Body.\r\n\r\n[^a]: first\r\n\r\n[^b]: second\r\n";

        assertThat(unsupported(markdown)).extracting(d -> d.line().getAsInt()).containsExactly(3, 5);
    }

    @Test
    void aFlexmarkTreeReportsWithTheLinesOfItsSource() {
        String markdown = "Body.\n\n[^a]: plain uncited\n";

        assertThat(unsupportedOf(NORMAL.render(new FlexmarkMarkdownParser().parse(markdown)).diagnostics()))
                .containsExactly(uncited("[^a]: plain uncited", 3));
    }

    // ------------------------------------------------------------ not reported: the note is shown

    @Test
    void aNoteCitingOnlyItselfIsShownSoNotReported() throws IOException {
        String markdown = "Body.\n\n[^a]: A cites itself [^a]\n";
        MarkdownComposer.Rendered rendered = NORMAL.render(markdown);

        assertThat(unsupportedOf(rendered.diagnostics())).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).contains("A cites itself");
    }

    @Test
    void aNoteCitedOnlyInAnImageAltIsShownSoNotReported() throws IOException {
        String markdown = "Body ![alt [^a]](x.png).\n\n[^a]: cited in alt\n";
        MarkdownComposer.Rendered rendered = NORMAL.render(markdown);

        assertThat(unsupportedOf(rendered.diagnostics())).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).contains("cited in alt");
    }

    @Test
    void aNoteCitedFromAHeadingATableCellOrACustomBlockIsNotReported() {
        assertThat(unsupported("# Head [^h]\n\n[^h]: cited from heading\n")).isEmpty();
        assertThat(unsupported("| a |\n|---|\n| c [^t] |\n\n[^t]: cited from cell\n")).isEmpty();
        assertThat(unsupported("::: note\nin block [^c]\n:::\n\n[^c]: cited from custom block\n")).isEmpty();
    }

    @Test
    void aCitedLabelDefinedTwiceShowsTheFirstAndReportsTheSecond() throws IOException {
        // as GitHub: a reference reaches the first definition only, so the second is in no output
        String markdown = "Body [^a].\n\n[^a]: first def\n\n[^a]: second def\n";
        MarkdownComposer.Rendered rendered = NORMAL.render(markdown);

        assertThat(unsupportedOf(rendered.diagnostics())).containsExactly(uncited("[^a]: second def", 5));
        assertThat(pdfText(rendered.toPdfBytes())).contains("first def").doesNotContain("second def");
    }

    @Test
    void textWithoutADefinitionReportsNothing() {
        assertThat(unsupported("Body [^missing] and a[^ bracket.\n")).isEmpty();
        assertThat(unsupported("Body with no note at all.\n")).isEmpty();
    }

    @Test
    void aModelShowsEveryDefinitionItHoldsSoReportsNone() throws IOException {
        // render(MarkdownDocument): no reference cites note 7, yet the Notes section shows it
        MarkdownDocument model = new MarkdownDocument(List.of(
                new ParagraphNode(List.of(new TextRun("Body."))),
                new FootnotesNode(List.of(new FootnoteDefinitionNode(7,
                        List.of(new ParagraphNode(List.of(new TextRun("model note")))))))));
        MarkdownComposer.Rendered rendered = NORMAL.render(model);

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).contains("model note");
    }

    // ------------------------------------------------------------ strict mode

    @Test
    void strictModeRefusesADocumentWithAnUncitedNote() {
        assertThatThrownBy(() -> STRICT.render("Body.\n\n[^a]: plain uncited\n"))
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> assertThat(e.diagnostics())
                        .containsExactly(uncited("[^a]: plain uncited", 3)))
                .hasMessage("""
                        strict mode: 1 problem
                        line 3: footnote definition not used, not shown: "[^a]: plain uncited\"""");
    }

    @Test
    void strictModeAcceptsADocumentWhoseNotesAreAllShown() {
        assertThat(STRICT.render("Body [^a].\n\n[^a]: cited\n\n[^b]: cited by a [^a] [^b]\n")).isNotNull();
    }

    // ------------------------------------------------------------ helpers

    private static UnsupportedContent uncited(String raw, int line) {
        return place(UNCITED_FOOTNOTE, raw, line);
    }

    private static UnsupportedContent place(UnsupportedKind kind, String raw, int line) {
        return new UnsupportedContent(kind, raw, OptionalInt.of(line));
    }

    private static List<UnsupportedContent> unsupported(String markdown) {
        return unsupportedOf(NORMAL.render(markdown).diagnostics());
    }

    private static List<UnsupportedContent> unsupportedOf(List<MarkdownDiagnostic> diagnostics) {
        return diagnostics.stream()
                .filter(d -> d instanceof UnsupportedContent)
                .map(d -> (UnsupportedContent) d)
                .toList();
    }

    private static String pdfText(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static String docxXml(byte[] docx) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no word/document.xml");
    }
}
