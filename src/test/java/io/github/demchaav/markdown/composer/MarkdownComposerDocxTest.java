package io.github.demchaav.markdown.composer;

import com.demcha.compose.document.api.Beta;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.model.TocNode;
import io.github.demchaav.markdown.render.BookTocRenderer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.AcademicTheme;
import io.github.demchaav.markdown.theme.packs.BusinessReportTheme;
import io.github.demchaav.markdown.theme.packs.GitHubTheme;
import io.github.demchaav.markdown.theme.packs.MinimalTheme;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies the {@code @Beta} DOCX export surface on {@link MarkdownComposer.Rendered} —
 * byte array, file, and stream sinks — across Markdown features, themes, and full-size
 * real documents.
 */
class MarkdownComposerDocxTest {

    private static final String KITCHEN_SINK = """
            ---
            title: DOCX Beta Sample
            subtitle: Semantic export check
            author: Test Suite
            date: 2026-11-30
            ---

            [TOC]

            # Overview

            Intro with **bold**, *italic*, ~~strike~~, `inlineCode`, and a [link](https://example.com).[^1]

            ## Lists and Tasks

            - first bullet
            - second bullet
                - nested item
            1. ordered one
            2. ordered two

            - [x] finished task
            - [ ] open task

            ## Code and Quotes

            ```java
            public static void main(String[] args) {
                System.out.println("Hello DOCX");
            }
            ```

            > A blockquote with *emphasis*.

            > [!WARNING]
            > Watch out for edge cases in beta output.

            ---

            ## Data Table

            | Column A | Column B | Column C |
            | :--- | :---: | ---: |
            | Left cell | Center cell | Right cell |
            | Alpha | Beta | Gamma |

            [^1]: Footnote body text.
            """;

    @TempDir
    Path tmp;

    private static void assertValidZipHeader(byte[] bytes) {
        assertThat(bytes.length).isGreaterThan(1000);
        assertThat(bytes[0]).isEqualTo((byte) 'P');
        assertThat(bytes[1]).isEqualTo((byte) 'K');
    }

    private static String extractDocxText(byte[] docxBytes) throws Exception {
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docxBytes));
             XWPFWordExtractor extractor = new XWPFWordExtractor(doc)) {
            return extractor.getText();
        }
    }

    @Test
    void docxMethodsAreMarkedBeta() throws Exception {
        Method toBytes = MarkdownComposer.Rendered.class.getMethod("toDocxBytes");
        Method writePath = MarkdownComposer.Rendered.class.getMethod("writeDocx", Path.class);
        Method writeStream = MarkdownComposer.Rendered.class.getMethod("writeDocx", OutputStream.class);

        assertThat(toBytes.isAnnotationPresent(Beta.class)).isTrue();
        assertThat(writePath.isAnnotationPresent(Beta.class)).isTrue();
        assertThat(writeStream.isAnnotationPresent(Beta.class)).isTrue();
    }

    @Test
    void exportsKitchenSinkToBytesPathAndStream() throws Exception {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render(KITCHEN_SINK);

        byte[] bytes = rendered.toDocxBytes();
        assertValidZipHeader(bytes);

        Path outFile = tmp.resolve("kitchen-sink.docx");
        rendered.writeDocx(outFile);
        assertValidZipHeader(Files.readAllBytes(outFile));

        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        rendered.writeDocx(baos);
        assertValidZipHeader(baos.toByteArray());

        // CodeBlockRenderer uses non-breaking spaces to preserve indentation; normalise for substring checks.
        String text = extractDocxText(bytes).replace('\u00A0', ' ');
        assertThat(text)
                .contains("DOCX Beta Sample")
                .contains("Overview")
                .contains("inlineCode")
                .contains("first bullet")
                .contains("nested item")
                .contains("finished task")
                .contains("Hello DOCX")
                .contains("Watch out for edge cases in beta output.")
                .contains("Left cell")
                .contains("Right cell")
                .contains("Footnote body text.");

        // Bold, italic and strikethrough inline decorations survive as native Word run properties.
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            List<XWPFRun> allRuns = doc.getParagraphs().stream()
                    .map(XWPFParagraph::getRuns)
                    .flatMap(List::stream)
                    .toList();
            assertThat(allRuns).anySatisfy(r -> {
                assertThat(r.text()).contains("bold");
                assertThat(r.isBold()).isTrue();
            });
            assertThat(allRuns).anySatisfy(r -> {
                assertThat(r.text()).contains("italic");
                assertThat(r.isItalic()).isTrue();
            });
            assertThat(allRuns).anySatisfy(r -> {
                assertThat(r.text()).contains("strike");
                assertThat(r.isStrikeThrough()).isTrue();
            });
        }
    }

    @Test
    void sameRenderedInstanceCanEmitBothPdfAndDocx() throws Exception {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render("# Dual Output\n\nRendered once, written to PDF and DOCX.");

        byte[] pdf = rendered.toPdfBytes();
        byte[] docx = rendered.toDocxBytes();

        assertThat(new String(pdf, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
        assertValidZipHeader(docx);
        assertThat(extractDocxText(docx)).contains("Dual Output").contains("PDF and DOCX");
    }

    @Test
    void rendersEmptyDocumentToValidDocx() throws Exception {
        byte[] docx = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render("")
                .toDocxBytes();

        assertValidZipHeader(docx);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            assertThat(doc.getBodyElements()).isNotNull();
        }
    }

    @Test
    void rendersAcrossAllBuiltInThemes() throws Exception {
        List<MarkdownTheme> themes = List.of(
                DefaultMarkdownTheme.light(),
                DefaultMarkdownTheme.dark(),
                GitHubTheme.light(),
                GitHubTheme.dark(),
                AcademicTheme.light(),
                MinimalTheme.light(),
                BusinessReportTheme.light()
        );

        for (MarkdownTheme theme : themes) {
            byte[] docx = MarkdownComposer.create(theme).render(KITCHEN_SINK).toDocxBytes();
            assertValidZipHeader(docx);
            assertThat(extractDocxText(docx)).contains("Overview").contains("Left cell");
        }
    }

    @Test
    void rendersShowcaseAndManualToValidDocx() throws Exception {
        Path readmeAssets = Path.of("assets", "readme");

        byte[] showcaseDocx = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .renderFile(readmeAssets.resolve("showcase.md"))
                .toDocxBytes();
        assertValidZipHeader(showcaseDocx);
        assertThat(extractDocxText(showcaseDocx)).contains("GraphCompose Markdown");

        MarkdownTheme base = DefaultMarkdownTheme.light();
        MarkdownTheme manualTheme = MarkdownTheme.builder(base)
                .renderer(TocNode.class, new BookTocRenderer())
                .tokens(base.tokens().withFooter(
                        FooterTokens.pageNumbers().withColor(base.tokens().colors().muted())))
                .imageResolver(new DefaultImageResolver(readmeAssets))
                .build();
        byte[] manualDocx = MarkdownComposer.builder()
                .theme(manualTheme)
                .smartPunctuation(true)
                .build()
                .renderFile(readmeAssets.resolve("manual.md"))
                .toDocxBytes();
        assertValidZipHeader(manualDocx);
        assertThat(extractDocxText(manualDocx))
                .contains("GraphCompose Markdown")
                .contains("What is this?");
    }

    @Test
    void vectorEmojiCarriesUnicodeCodepointInDocxAltText() throws Exception {
        // graph-compose-emoji is on the test classpath; GraphCompose 2.4+ populates SvgIcon.text()
        // with the Unicode emoji sequence and the DOCX backend writes it into the drawing's descr.
        byte[] docx = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render("Launch :rocket: now")
                .toDocxBytes();

        assertValidZipHeader(docx);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            String xml = doc.getDocument().xmlText();
            assertThat(xml).contains("descr=\"\uD83D\uDE80\"");
        }
    }
}
