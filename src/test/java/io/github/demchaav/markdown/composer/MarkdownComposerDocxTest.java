package io.github.demchaav.markdown.composer;

import com.demcha.compose.document.api.Beta;
import com.demcha.compose.document.exceptions.DocumentRenderingException;
import com.demcha.compose.document.exceptions.MissingBackendException;
import com.vladsch.flexmark.parser.Parser;
import io.github.demchaav.markdown.extension.BundledFonts;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.TocNode;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.render.BookTocRenderer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.AcademicTheme;
import io.github.demchaav.markdown.theme.packs.BusinessReportTheme;
import io.github.demchaav.markdown.theme.packs.GitHubTheme;
import io.github.demchaav.markdown.theme.packs.MinimalTheme;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;
import io.github.demchaav.markdown.theme.tokens.ShapeTokens;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTDrawing;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Verifies the {@code @Beta} DOCX export surface on {@link MarkdownComposer.Rendered} —
 * byte array, file, and stream sinks — across Markdown features, themes, renderers,
 * alternative entry points, error contracts, and full-size real documents.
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

            Intro with **bold**, *italic*, ***bold italic***, ~~strike~~, `inlineCode`, and a [link](https://example.com).[^1]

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

            > A blockquote with *quoted emphasis*.

            > [!WARNING]
            > Watch out for edge cases in beta output.

            :::callout tip
            Custom callout body.
            :::

            ![missing diagram](no-such-file.png)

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

    /** Collects every run in the document, including paragraphs nested inside tables/panels. */
    private static List<XWPFRun> allRuns(XWPFDocument doc) {
        List<XWPFRun> out = new ArrayList<>();
        for (XWPFParagraph p : doc.getParagraphs()) {
            out.addAll(p.getRuns());
        }
        collectTableRuns(doc.getTables(), out);
        return out;
    }

    private static void collectTableRuns(List<XWPFTable> tables, List<XWPFRun> out) {
        for (XWPFTable table : tables) {
            for (XWPFTableRow row : table.getRows()) {
                for (XWPFTableCell cell : row.getTableCells()) {
                    for (XWPFParagraph p : cell.getParagraphs()) {
                        out.addAll(p.getRuns());
                    }
                    collectTableRuns(cell.getTables(), out);
                }
            }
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
    void exportsKitchenSinkToBytesPathAndStreamWithNativeDecorations() throws Exception {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render(KITCHEN_SINK);

        byte[] bytes = rendered.toDocxBytes();
        assertValidZipHeader(bytes);

        Path outFile = tmp.resolve("kitchen-sink.docx");
        rendered.writeDocx(outFile);
        byte[] fileBytes = Files.readAllBytes(outFile);
        assertValidZipHeader(fileBytes);
        assertThat(extractDocxText(fileBytes)).contains("DOCX Beta Sample").contains("Left cell");

        // writeDocx(OutputStream) must write a valid DOCX without closing the caller's stream.
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        AtomicBoolean closed = new AtomicBoolean(false);
        OutputStream guarded = new FilterOutputStream(baos) {
            @Override
            public void close() throws IOException {
                closed.set(true);
                super.close();
            }
        };
        rendered.writeDocx(guarded);
        assertThat(closed).isFalse();
        byte[] streamBytes = baos.toByteArray();
        assertValidZipHeader(streamBytes);
        assertThat(extractDocxText(streamBytes)).contains("DOCX Beta Sample").contains("Footnote body text.");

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
                .contains("Custom callout body.")
                .contains("[missing diagram]")
                .contains("Left cell")
                .contains("Right cell")
                .contains("Footnote body text.");

        // Verify native Word run properties across BOTH body paragraphs and table-backed panels/tables.
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(bytes))) {
            List<XWPFRun> runs = allRuns(doc);

            // Body inline runs (exact flags, including negative checks).
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).isEqualTo("bold");
                assertThat(r.isBold()).isTrue();
                assertThat(r.isItalic()).isFalse();
                assertThat(r.isStrikeThrough()).isFalse();
            });
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).isEqualTo("italic");
                assertThat(r.isBold()).isFalse();
                assertThat(r.isItalic()).isTrue();
                assertThat(r.isStrikeThrough()).isFalse();
            });
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).isEqualTo("bold italic");
                assertThat(r.isBold()).isTrue();
                assertThat(r.isItalic()).isTrue();
                assertThat(r.isStrikeThrough()).isFalse();
            });
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).isEqualTo("strike");
                assertThat(r.isStrikeThrough()).isTrue();
            });

            // Non-inline renderer decoration fixes:
            // FrontMatterRenderer bold title & italic subtitle
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).contains("DOCX Beta Sample");
                assertThat(r.isBold()).isTrue();
            });
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).contains("Semantic export check");
                assertThat(r.isItalic()).isTrue();
            });
            // TableRenderer bold header cell (inside XWPFTable)
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).contains("Column A");
                assertThat(r.isBold()).isTrue();
            });
            // AlertRenderer bold title (inside panel XWPFTable)
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).contains("Warning");
                assertThat(r.isBold()).isTrue();
            });
            // QuoteRenderer italic emphasis (inside panel XWPFTable)
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).contains("quoted emphasis");
                assertThat(r.isItalic()).isTrue();
            });
            // ImageRenderer italic fallback alt text
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).contains("[missing diagram]");
                assertThat(r.isItalic()).isTrue();
            });
            // FootnotesRenderer bold "Notes" title
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).isEqualTo("Notes");
                assertThat(r.isBold()).isTrue();
            });
        }
    }

    @Test
    void bookTocTitleIsBoldInDocx() throws Exception {
        MarkdownTheme base = DefaultMarkdownTheme.light();
        MarkdownTheme theme = MarkdownTheme.builder(base)
                .renderer(TocNode.class, new BookTocRenderer("Contents"))
                .build();

        byte[] docx = MarkdownComposer.create(theme)
                .render("[TOC]\n\n# First Section\n\nBody.\n")
                .toDocxBytes();

        assertValidZipHeader(docx);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            assertThat(allRuns(doc)).anySatisfy(r -> {
                assertThat(r.text()).contains("Contents");
                assertThat(r.isBold()).isTrue();
            });
        }
    }

    @Test
    void nonUnderlinedBoldLinkPreservesBoldInDocx() throws Exception {
        MarkdownTheme base = DefaultMarkdownTheme.light();
        var t = base.tokens();
        ShapeTokens shapes = new ShapeTokens(t.shape().panelCornerRadius(), t.shape().ruleThickness(), false);
        var noUnderlineTokens = new io.github.demchaav.markdown.theme.tokens.MarkdownTokens(
                t.colors(), t.typography(), t.spacing(), shapes, t.page(), t.syntax(), t.alertColors(), t.footer());
        MarkdownTheme theme = MarkdownTheme.builder(base).tokens(noUnderlineTokens).build();

        byte[] docx = MarkdownComposer.create(theme)
                .render("Visit [**GraphCompose**](https://example.com) and [*Docs*](https://example.com/docs).")
                .toDocxBytes();

        assertValidZipHeader(docx);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            List<XWPFRun> runs = allRuns(doc);
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).contains("GraphCompose");
                assertThat(r.isBold()).isTrue();
            });
            assertThat(runs).anySatisfy(r -> {
                assertThat(r.text()).contains("Docs");
                assertThat(r.isItalic()).isTrue();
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
            assertThat(doc.getParagraphs()).isNotEmpty();
        }
    }

    @Test
    void writeDocxRejectsNullArgumentsFast() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render("# Null check");

        assertThatThrownBy(() -> rendered.writeDocx((Path) null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> rendered.writeDocx((OutputStream) null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void rendersBundledJetBrainsMonoFontToDocx() throws Exception {
        MarkdownTheme theme = BundledFonts.jetBrainsMonoCode(DefaultMarkdownTheme.light());
        byte[] docx = MarkdownComposer.create(theme)
                .render("# Code\n\n```java\nint answer = 42;\n```\n")
                .toDocxBytes();

        assertValidZipHeader(docx);
        assertThat(extractDocxText(docx).replace('\u00A0', ' ')).contains("int answer = 42;");
    }

    @Test
    void rendersAlternativeEntryPointsToDocx() throws Exception {
        MarkdownComposer composer = MarkdownComposer.create(DefaultMarkdownTheme.light());

        com.vladsch.flexmark.util.ast.Document flexmarkDoc =
                Parser.builder().build().parse("# From Flexmark\n\nDirect tree.");
        assertThat(extractDocxText(composer.render(flexmarkDoc).toDocxBytes()))
                .contains("From Flexmark").contains("Direct tree.");

        MarkdownDocument semanticDoc = new MarkdownDocument(List.of(
                new HeadingNode(1, List.of(new TextRun("From Model"))),
                new ParagraphNode(List.of(new TextRun("Hand built.")))));
        assertThat(extractDocxText(composer.render(semanticDoc).toDocxBytes()))
                .contains("From Model").contains("Hand built.");

        assertValidZipHeader(composer.render((String) null).toDocxBytes());
        assertValidZipHeader(MarkdownComposer.builder().theme(DefaultMarkdownTheme.light())
                .customBlocks(false).build().render((String) null).toDocxBytes());

        Path mdFile = tmp.resolve("from-file.md");
        Files.writeString(mdFile, "# From File\n\n![alt](missing.png)\n");
        byte[] fileDocx = composer.renderFile(mdFile, source -> Optional.empty()).toDocxBytes();
        assertThat(extractDocxText(fileDocx)).contains("From File").contains("[alt]");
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
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(showcaseDocx));
             XWPFWordExtractor ex = new XWPFWordExtractor(doc)) {
            assertThat(ex.getText()).contains("GraphCompose Markdown");
            assertThat(doc.getAllPictures()).isNotEmpty();
        }

        MarkdownTheme base = DefaultMarkdownTheme.light();
        MarkdownTheme manualTheme = MarkdownTheme.builder(base)
                .renderer(TocNode.class, new BookTocRenderer())
                .tokens(base.tokens().withFooter(
                        FooterTokens.pageNumbers().withColor(base.tokens().colors().muted())))
                .build();
        byte[] manualDocx = MarkdownComposer.builder()
                .theme(manualTheme)
                .smartPunctuation(true)
                .build()
                .renderFile(readmeAssets.resolve("manual.md"))
                .toDocxBytes();
        assertValidZipHeader(manualDocx);
        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(manualDocx));
             XWPFWordExtractor ex = new XWPFWordExtractor(doc)) {
            assertThat(ex.getText()).contains("GraphCompose Markdown").contains("What is this?");
            assertThat(doc.getFooterList()).isNotEmpty();
        }
    }

    @Test
    void vectorEmojiCarriesUnicodeCodepointInDocxAltText() throws Exception {
        // graph-compose-emoji is on the test classpath; GraphCompose 2.4+ populates SvgIcon.text()
        // with the Unicode emoji sequence and the DOCX backend writes it into the drawing's descr.
        byte[] docx = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render("Launch :rocket: now")
                .toDocxBytes();

        assertValidZipHeader(docx);
        String text = extractDocxText(docx);
        assertThat(text).contains("Launch").contains("now").doesNotContain(":rocket:");

        try (XWPFDocument doc = new XWPFDocument(new ByteArrayInputStream(docx))) {
            List<String> descriptions = new ArrayList<>();
            for (XWPFRun run : allRuns(doc)) {
                for (CTDrawing drawing : run.getCTR().getDrawingList()) {
                    drawing.getInlineList().forEach(inline -> {
                        if (inline.getDocPr() != null && inline.getDocPr().getDescr() != null) {
                            descriptions.add(inline.getDocPr().getDescr());
                        }
                    });
                }
            }
            assertThat(descriptions).contains("\uD83D\uDE80");
        }
    }

    @Test
    void absentDocxBackendThrowsDocumentRenderingExceptionWrappingMissingBackend() throws Exception {
        // Build an isolated ClassLoader containing the current test classpath MINUS
        // graph-compose-render-docx, proving the documented single-exception contract when
        // consumers omit the optional DOCX artifact.
        List<URL> urls = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!entry.contains("graph-compose-render-docx")) {
                urls.add(Path.of(entry).toUri().toURL());
            }
        }
        ClassLoader prev = Thread.currentThread().getContextClassLoader();
        try (URLClassLoader isolated = new URLClassLoader(urls.toArray(URL[]::new),
                ClassLoader.getPlatformClassLoader())) {
            Thread.currentThread().setContextClassLoader(isolated);
            Class<?> composerClass = isolated.loadClass(MarkdownComposer.class.getName());
            Class<?> themeClass = isolated.loadClass(MarkdownTheme.class.getName());
            Class<?> defaultThemeClass = isolated.loadClass(DefaultMarkdownTheme.class.getName());
            Object theme = defaultThemeClass.getMethod("light").invoke(null);
            Object composer = composerClass.getMethod("create", themeClass).invoke(null, theme);
            Object rendered = composerClass.getMethod("render", String.class).invoke(composer, "# Hi");

            assertThatThrownBy(() -> {
                try {
                    rendered.getClass().getMethod("toDocxBytes").invoke(rendered);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
            })
                    .satisfies(ex -> {
                        assertThat(ex.getClass().getName()).isEqualTo(DocumentRenderingException.class.getName());
                        assertThat(ex.getCause()).isNotNull();
                        assertThat(ex.getCause().getClass().getName()).isEqualTo(MissingBackendException.class.getName());
                    });
        } finally {
            Thread.currentThread().setContextClassLoader(prev);
        }
    }

    /** A layout failure is named as the DOCX export names it: its message, else its class name. */
    @Test
    void aLayoutFailureIsNamedByItsMessageOrItsClassName() {
        assertThat(MarkdownComposer.reasonOf(new IllegalStateException("too tall"))).isEqualTo("too tall");
        assertThat(MarkdownComposer.reasonOf(new IllegalStateException()))
                .isEqualTo("java.lang.IllegalStateException");
        assertThat(MarkdownComposer.reasonOf(new IllegalArgumentException(" \n")))
                .isEqualTo("java.lang.IllegalArgumentException");
    }
}
