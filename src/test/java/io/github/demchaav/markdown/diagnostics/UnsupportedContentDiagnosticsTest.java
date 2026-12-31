package io.github.demchaav.markdown.diagnostics;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.composer.UnsupportedMarkdownException;
import io.github.demchaav.markdown.model.CodeBlockNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.UnsupportedBlockNode;
import io.github.demchaav.markdown.model.inline.CodeRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.model.inline.UnsupportedInlineRun;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.FORMULA;
import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.HTML_BLOCK;
import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.HTML_INLINE;
import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.MERMAID;
import static io.github.demchaav.markdown.diagnostics.UnsupportedKind.UNCITED_FOOTNOTE;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The content a document shows as its Markdown source — raw HTML, formulas, Mermaid — is reported
 * at every place, with its line, in document order; strict mode refuses it listing every place;
 * the default mode keeps the output as it was.
 */
class UnsupportedContentDiagnosticsTest {

    private static final MarkdownTheme LIGHT = DefaultMarkdownTheme.light();
    private static final MarkdownComposer NORMAL = MarkdownComposer.create(LIGHT);
    private static final MarkdownComposer STRICT = MarkdownComposer.builder().theme(LIGHT).strictMode(true).build();

    @TempDir
    Path tmp;

    // ------------------------------------------------------------ each kind

    @Test
    void aRawHtmlBlockIsReportedWithItsLine() {
        assertThat(unsupported("Intro\n\n<div>\nraw *html*\n</div>\n"))
                .containsExactly(place(HTML_BLOCK, "<div>\nraw *html*\n</div>\n", 3));
    }

    @Test
    void anHtmlCommentBlockIsReportedAsBlockHtml() {
        assertThat(unsupported("<!-- a note -->\n"))
                .containsExactly(place(HTML_BLOCK, "<!-- a note -->\n", 1));
    }

    @Test
    void inlineHtmlTagsAndCommentsAreReportedButALineBreakIsRendered() {
        assertThat(unsupported("a <u>b</u> c <!-- x --> d<br>e\n"))
                .containsExactly(place(HTML_INLINE, "<u>", 1), place(HTML_INLINE, "</u>", 1),
                        place(HTML_INLINE, "<!-- x -->", 1));
    }

    @Test
    void aTagWrittenInACodeSpanDoesNotTakeTheLineOfTheRealTag() {
        assertThat(unsupported("Use `<u>` like this.\n\nSome text\n\n<u>real</u>\n"))
                .containsExactly(place(HTML_INLINE, "<u>", 5), place(HTML_INLINE, "</u>", 5));
        assertThat(unsupported("<b>x</b> and `<b>` code\n\nlater <b>y</b>\n"))
                .extracting(d -> d.line().getAsInt())
                .containsExactly(1, 1, 3, 3);
        // alt text and an undefined reference show their tags as text, not as HTML places
        assertThat(unsupported("[<u>a</u>]\n\nline3 <u>b</u>\n"))
                .containsExactly(place(HTML_INLINE, "<u>", 3), place(HTML_INLINE, "</u>", 3));
        assertThat(unsupported("![<u>a</u>](x.png) text\n\nline3 <u>b</u>\n"))
                .containsExactly(place(HTML_INLINE, "<u>", 3), place(HTML_INLINE, "</u>", 3));
    }

    @Test
    void anInlineFormulaIsReportedWithItsDelimiters() {
        assertThat(unsupported("Energy:\n$E = mc^2$.\n"))
                .containsExactly(place(FORMULA, "$E = mc^2$", 2));
    }

    @Test
    void aBlockFormulaIsReportedOnceFromItsOpeningLine() {
        assertThat(unsupported("Text.\n\n$$\n\\frac{a}{b}\n$$\n\nAnd $$x+y$$ inline.\n"))
                .containsExactly(place(FORMULA, "$$\n\\frac{a}{b}\n$$", 3), place(FORMULA, "$$x+y$$", 7));
    }

    @Test
    void aMermaidFenceIsReportedWithItsCode() {
        assertThat(unsupported("# Flow\n\n```mermaid\nflowchart TD\n  A --> B\n```\n"))
                .containsExactly(place(MERMAID, "flowchart TD\n  A --> B", 3));
        assertThat(unsupported("~~~ Mermaid title\ngraph LR\n~~~\n"))
                .containsExactly(place(MERMAID, "graph LR", 1));
    }

    // ------------------------------------------------------------ several, nested, ordered

    @Test
    void everyPlaceInOneDocumentIsReportedInDocumentOrderWithItsLine() {
        String markdown = """
                # Title with $t$

                Body <b>bold</b> and $x$.[^1]

                [^1]: A note with <sup>2</sup> and $n$.

                - item <span>s</span>
                  > quoted $q$

                | A | B |
                |---|---|
                | <i>c</i> | $$y$$ |

                > [!NOTE]
                > alert <mark>m</mark>

                :::tip
                custom $c$ block
                :::

                ```mermaid
                graph LR
                ```

                <div>end</div>
                """;

        List<UnsupportedContent> found = unsupported(markdown);

        assertThat(found).extracting(UnsupportedContent::kind, UnsupportedContent::raw, d -> d.line().getAsInt())
                .containsExactly(
                        tuple(FORMULA, "$t$", 1),
                        tuple(HTML_INLINE, "<b>", 3), tuple(HTML_INLINE, "</b>", 3), tuple(FORMULA, "$x$", 3),
                        tuple(HTML_INLINE, "<span>", 7), tuple(HTML_INLINE, "</span>", 7), tuple(FORMULA, "$q$", 8),
                        tuple(HTML_INLINE, "<i>", 12), tuple(HTML_INLINE, "</i>", 12), tuple(FORMULA, "$$y$$", 12),
                        tuple(HTML_INLINE, "<mark>", 15), tuple(HTML_INLINE, "</mark>", 15),
                        tuple(FORMULA, "$c$", 18),
                        tuple(MERMAID, "graph LR", 21),
                        tuple(HTML_BLOCK, "<div>end</div>\n", 25),
                        // the footnote is rendered at the end, so it is reported there
                        tuple(HTML_INLINE, "<sup>", 5), tuple(HTML_INLINE, "</sup>", 5), tuple(FORMULA, "$n$", 5));
    }

    @Test
    void formulasInsideEmphasisAndLinksAreFoundAsWritten() {
        assertThat(unsupported("**bold $b$** and _$a *i* c$_ and [see $l$](https://x.org)\n"))
                .containsExactly(place(FORMULA, "$b$", 1), place(FORMULA, "$a *i* c$", 1), place(FORMULA, "$l$", 1));
    }

    @Test
    void anHtmlBlockInsideACustomBlockGetsItsLine() {
        assertThat(unsupported("Intro\n\n:::note\n<div>raw</div>\n:::\n"))
                .containsExactly(place(HTML_BLOCK, "<div>raw</div>\n", 4));
    }

    @Test
    void anUnreferencedFootnoteIsReportedWholeNotForThePlacesInIt() {
        // it is not rendered, so its HTML and formula are not places of their own: the whole
        // definition is reported once, after the body's places
        assertThat(unsupported("Text $a$.\n\n[^lost]: <u>never shown</u> $x$\n"))
                .containsExactly(place(FORMULA, "$a$", 1),
                        place(UNCITED_FOOTNOTE, "[^lost]: <u>never shown</u> $x$", 3));
    }

    @Test
    void customBlocksOffReportsTheSamePlaces() {
        String markdown = "a <u>b</u>\n\n$x$\n\n```mermaid\ng\n```\n";
        MarkdownComposer plain = MarkdownComposer.builder().theme(LIGHT).customBlocks(false).build();

        assertThat(unsupportedOf(plain.render(markdown).diagnostics())).isEqualTo(unsupported(markdown));
    }

    @Test
    void windowsLineEndsGiveTheSameLines() {
        String unix = "a\n\n<u>b</u>\n\n$x$\n\n<div>c</div>\n";
        assertThat(unsupported(unix.replace("\n", "\r\n")))
                .extracting(d -> d.line().getAsInt())
                .containsExactly(3, 3, 5, 7);
        MarkdownComposer plain = MarkdownComposer.builder().theme(LIGHT).customBlocks(false).build();
        assertThat(unsupportedOf(plain.render(unix.replace("\n", "\r\n")).diagnostics()))
                .extracting(d -> d.line().getAsInt())
                .containsExactly(3, 3, 5, 7);
        // the ::: pre-pass reads the text with its line ends normalised, and so do the places
        assertThat(unsupported("a\r\n\r\n$$\r\nx\r\n$$\r\n"))
                .containsExactly(place(FORMULA, "$$\nx\n$$", 3));
    }

    // ------------------------------------------------------------ not errors

    @ParameterizedTest
    @ValueSource(strings = {
            "Prices: $250.00, $5 and $10, from $5-$10, $1,000 or $2.",
            "Escaped \\$x\\$ and a \\$5 bill.",
            "A lone $ sign, $ x$ and $x $ are not formulas.",
            "Code `$x$` and `<u>` and `$$y$$` in spans.",
            "```python\nprice = \"$x$ <u>\"\n```",
            "```\n$$\na\n$$\n<div>\n```",
            "    indented $x$ <u> code",
            "Line<br>break and <br/> and <br />.",
            "Empty $$ $$ display.",
            "A span $a `x` b$ is cut by the code in it.",
            "An image ![$x$ <u>](images/small.png) alt.",
            "A link to [docs](https://example.com/$x$).",
            "&lt;u&gt; is an entity, not a tag.",
            "| a | b |\n|---|---|\n| `$x$` | \\<u> |"})
    void ordinaryTextCodeAndEscapesAreNotReported(String markdown) {
        assertThat(unsupported(markdown)).isEmpty();
        assertThat(STRICT.render(markdown)).isNotNull();
    }

    // ------------------------------------------------------------ normal mode keeps the output

    @Test
    void normalModeKeepsTheSourceTextInEveryOutput() throws IOException {
        String markdown = "Tag <u>under</u> and $E = mc^2$.\n\n```mermaid\nflowchart TD\n```\n\n<div>block</div>\n";
        MarkdownComposer.Rendered rendered = NORMAL.render(markdown);

        String pdf = pdfText(rendered.toPdfBytes());
        assertThat(pdf).contains("<u>under</u>", "$E = mc^2$", "flowchart TD", "<div>block</div>");
        String docx = docxXml(rendered.toDocxBytes());
        // code panels are built with no-break spaces
        assertThat(docx).contains("&lt;u>", "$E = mc^2$", "flowchart TD", "&lt;div>block&lt;/div>");
        assertThat(rendered.document().blocks().get(0)).isEqualTo(new ParagraphNode(List.of(
                new TextRun("Tag "), new UnsupportedInlineRun("<u>"), new TextRun("under"),
                new UnsupportedInlineRun("</u>"), new TextRun(" and $E = mc^2$."))));
        assertThat(unsupportedOf(rendered.diagnostics())).hasSize(5);
    }

    @Test
    void unsupportedContentComesFirstThenTheLostCharacters() {
        MarkdownComposer.Rendered rendered = NORMAL.render("Жук <u>x</u>\n\n$y$\n");

        List<MarkdownDiagnostic> all = rendered.diagnostics();

        assertThat(all).hasSize(6);
        assertThat(all.subList(0, 3)).containsExactly(
                place(HTML_INLINE, "<u>", 1), place(HTML_INLINE, "</u>", 1), place(FORMULA, "$y$", 3));
        assertThat(all.subList(3, 6)).allMatch(d -> d instanceof MissingGlyph);
        assertThat(rendered.toDocxBytes()).isNotEmpty();
        assertThat(rendered.diagnostics()).isEqualTo(all);
    }

    // ------------------------------------------------------------ strict mode

    @Test
    void strictModeRefusesInRenderListingEveryPlaceAtOnce() {
        String markdown = "<div>a</div>\n\nText <u>b</u> and $c$.\n\n```mermaid\ng\n```\n";
        List<UnsupportedContent> expected = unsupported(markdown);

        assertThatThrownBy(() -> STRICT.render(markdown))
                .isInstanceOf(UnsupportedMarkdownException.class)
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class,
                        e -> assertThat(e.diagnostics()).isEqualTo(expected).hasSize(5))
                .hasMessage("""
                        strict mode: 5 problems
                        line 1: unsupported block HTML kept as text: "<div>a</div>"
                        line 3: unsupported inline HTML kept as text: "<u>"
                        line 3: unsupported inline HTML kept as text: "</u>"
                        line 3: unsupported formula kept as text: "$c$"
                        line 5: unsupported Mermaid diagram kept as text: "g\"""");
    }

    @Test
    void strictModeRefusesOnlyTheUnsupportedContentNotTheCharactersAnOutputWouldLose() {
        // render() refuses before anything is built; the characters are an output's to check
        assertThatThrownBy(() -> STRICT.render("Жук $x$\n"))
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> assertThat(e.diagnostics())
                        .containsExactly(place(FORMULA, "$x$", 1)));
    }

    @Test
    void everyEntryPointReportsAndRefuses() throws IOException {
        String markdown = "Para\n\n<u>x</u> $y$\n";
        Path file = tmp.resolve("doc.md");
        Files.writeString(file, markdown, StandardCharsets.UTF_8);
        List<UnsupportedContent> expected = unsupported(markdown);

        assertThat(unsupportedOf(NORMAL.renderFile(file).diagnostics())).isEqualTo(expected);
        assertThat(unsupportedOf(NORMAL.render(new FlexmarkMarkdownParser().parse(markdown)).diagnostics()))
                .isEqualTo(expected);
        assertThatThrownBy(() -> STRICT.renderFile(file)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> STRICT.render(new FlexmarkMarkdownParser().parse(markdown)))
                .isInstanceOf(MarkdownDiagnosticsException.class);
    }

    @Test
    void aHandBuiltModelIsReportedWithoutLines() {
        MarkdownDocument model = new MarkdownDocument(List.of(
                new ParagraphNode(List.of(new TextRun("cost $5 and $x$ "), new UnsupportedInlineRun("<u>"),
                        new CodeRun("$c$"), new TextRun(" then $z$"))),
                new CodeBlockNode("mermaid", "graph LR"),
                new CodeBlockNode("java", "int $x$ = 1;"),
                new UnsupportedBlockNode("HtmlBlock", "<div>x</div>")));

        assertThat(unsupportedOf(NORMAL.render(model).diagnostics())).containsExactly(
                new UnsupportedContent(FORMULA, "$x$", OptionalInt.empty()),
                new UnsupportedContent(HTML_INLINE, "<u>", OptionalInt.empty()),
                new UnsupportedContent(FORMULA, "$z$", OptionalInt.empty()),
                new UnsupportedContent(MERMAID, "graph LR", OptionalInt.empty()),
                new UnsupportedContent(HTML_BLOCK, "<div>x</div>", OptionalInt.empty()));
        assertThatThrownBy(() -> STRICT.render(model))
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class,
                        e -> assertThat(e.diagnostics()).hasSize(5));
    }

    // ------------------------------------------------------------ the benchmark's strict checks

    /**
     * The benchmark's strict-mode checks count any {@link UnsupportedMarkdownException} as a
     * refusal. These pin that its formula and Mermaid blocks are refused for being formulas and a
     * diagram — not for a character the PDF would lose, which render() never looks at.
     */
    @Test
    void theBenchmarkFormulaAndMermaidBlocksAreRefusedForThatContent() throws IOException {
        String benchmark = Files.readString(Path.of("src/test/resources/markdown/benchmark/rendering-benchmark.md"),
                StandardCharsets.UTF_8);
        String formulas = block(benchmark, "### Mathematical Expressions", "### Footnotes");
        String mermaid = block(benchmark, "### Mermaid Diagram", "### Inline HTML");

        assertThatThrownBy(() -> STRICT.render(formulas).toPdfBytes())
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> assertThat(e.diagnostics())
                        .extracting(d -> ((UnsupportedContent) d).kind(), d -> ((UnsupportedContent) d).raw())
                        .containsExactly(tuple(FORMULA, "$E = mc^2$"),
                                tuple(FORMULA, "$$\n\\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}\n$$")));
        assertThatThrownBy(() -> STRICT.render(mermaid).toPdfBytes())
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> assertThat(e.diagnostics())
                        .singleElement()
                        .satisfies(d -> assertThat(((UnsupportedContent) d).kind()).isEqualTo(MERMAID)));
        // and neither block loses a character in the PDF, so nothing else could refuse it
        assertThat(NORMAL.render(formulas).diagnostics()).allMatch(d -> d instanceof UnsupportedContent);
        assertThat(NORMAL.render(mermaid).diagnostics()).allMatch(d -> d instanceof UnsupportedContent);
    }

    // ------------------------------------------------------------ helpers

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

    /** The benchmark text from a heading up to the next one, as the benchmark harness cuts it. */
    private static String block(String markdown, String from, String to) {
        int start = markdown.indexOf(from);
        int end = markdown.indexOf(to, start);
        assertThat(start).isNotNegative();
        assertThat(end).isGreaterThan(start);
        return markdown.substring(start, end);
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
                    InputStream in = zip;
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no word/document.xml");
    }
}
