package io.github.demchaav.markdown.diagnostics;

import com.demcha.compose.font.DefaultFonts;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.render.NodeRenderer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * With {@code :::} custom blocks on (the default) the document is mapped block by block, and every
 * diagnostic still names the line it stands on: inside a block, after one, and after a reference
 * definition that only one side of a fence can see.
 */
class CustomBlockLinesTest {

    private static final byte[] DAMAGED = "not a picture at all".getBytes(StandardCharsets.US_ASCII);

    /** No image resolves; the {@code brokenpng} emoji resolves to bytes that cannot be drawn. */
    private static final MarkdownTheme THEME = MarkdownTheme.builder(DefaultMarkdownTheme.light())
            .imageResolver(source -> Optional.empty())
            .emojiResolver(shortcode -> shortcode.equals("brokenpng") ? Optional.of(DAMAGED) : Optional.empty())
            .build();
    private static final MarkdownComposer COMPOSER = MarkdownComposer.create(THEME);
    private static final MarkdownComposer STRICT = MarkdownComposer.builder().theme(THEME).strictMode(true).build();

    private static List<UnavailableImage> unavailable(String markdown) {
        return COMPOSER.render(markdown).diagnostics().stream()
                .filter(UnavailableImage.class::isInstance).map(UnavailableImage.class::cast).toList();
    }

    private static List<UnsupportedContent> unsupported(String markdown) {
        return COMPOSER.render(markdown).diagnostics().stream()
                .filter(UnsupportedContent.class::isInstance).map(UnsupportedContent.class::cast).toList();
    }

    @Test
    void aReferenceDefinedInsideABlockIsNotAnImageAfterIt() {
        // [ref] is defined inside the block only, so the reference after the block is text.
        String markdown = """
                :::note

                [ref]: gone.png

                :::

                Used after the block: ![r][ref]

                ![later](gone.png)
                """;

        assertThat(unavailable(markdown)).containsExactly(
                new UnavailableImage("gone.png", "later", OptionalInt.of(9)));
    }

    @Test
    void aReferenceDefinedBeforeABlockIsNotAnImageInsideIt() {
        // A block is parsed on its own: the definition above it does not reach its content.
        String markdown = """
                [ref]: gone.png

                :::note
                ![in][ref]
                :::

                ![after](gone.png)
                """;

        assertThat(unavailable(markdown)).containsExactly(
                new UnavailableImage("gone.png", "after", OptionalInt.of(7)));
    }

    @Test
    void anImageAfterADashesLineBesideABlockNamesItsLine() {
        // the --- lines after the block are Markdown, not front matter that hid the images
        String markdown = """
                :::note
                ---
                ![one](gone.png)
                :::
                --- words ![not read](gone.png)
                ![two](gone.png)

                ---

                ![three](gone.png)
                """;

        assertThat(unavailable(markdown)).extracting(UnavailableImage::alt, UnavailableImage::line)
                .containsExactly(tuple("one", OptionalInt.of(3)), tuple("two", OptionalInt.of(6)),
                        tuple("three", OptionalInt.of(10)));
    }

    @Test
    void theSameImageInsideAndAfterABlockNamesTwoLines() {
        // The fence line's own text is not content, though it reads like an image.
        String markdown = """
                :::note ![x](gone.png)
                ![one](gone.png)
                :::

                ![two](gone.png)
                """;

        assertThat(unavailable(markdown)).extracting(UnavailableImage::alt, UnavailableImage::line)
                .containsExactly(tuple("one", OptionalInt.of(2)), tuple("two", OptionalInt.of(5)));
        assertThat(unavailable(markdown)).extracting(MarkdownDiagnostic::message).containsExactly(
                "line 2: image not shown: gone.png (alt text kept)",
                "line 5: image not shown: gone.png (alt text kept)");
    }

    @Test
    void anImageInANestedBlockNamesItsLine() {
        String markdown = """
                Intro

                :::note
                Outer text

                :::tip
                ![deep](gone.png)
                :::

                ![outer](gone.png)
                :::

                ![after](gone.png)
                """;

        assertThat(unavailable(markdown)).extracting(UnavailableImage::alt, UnavailableImage::line)
                .containsExactly(
                        tuple("deep", OptionalInt.of(7)),
                        tuple("outer", OptionalInt.of(10)),
                        tuple("after", OptionalInt.of(13)));
    }

    @Test
    void anEmojiOnAFenceLineIsNotContent() {
        String markdown = """
                :::note :brokenpng:
                Inside :brokenpng:
                :::

                After :brokenpng:
                """;

        assertThat(unavailable(markdown)).extracting(UnavailableImage::source, UnavailableImage::line)
                .containsExactly(tuple("brokenpng", OptionalInt.of(2)), tuple("brokenpng", OptionalInt.of(5)));
    }

    @Test
    void anEmojiInAReferenceDefinedOnlyInsideABlockIsTextAfterIt() {
        String markdown = """
                :::note

                [ref]: https://example.com

                :::

                See [:brokenpng:][ref]

                And :brokenpng:
                """;

        assertThat(unavailable(markdown)).containsExactly(
                new UnavailableImage("brokenpng", ":brokenpng:", OptionalInt.of(9)));
    }

    @Test
    void inlineHtmlOnAFenceLineIsNotContent() {
        String markdown = """
                :::note <kbd>k</kbd>
                Inside <kbd>k</kbd>
                :::

                After <kbd>k</kbd>
                """;

        assertThat(unsupported(markdown)).extracting(UnsupportedContent::raw, UnsupportedContent::line)
                .containsExactly(
                        tuple("<kbd>", OptionalInt.of(2)), tuple("</kbd>", OptionalInt.of(2)),
                        tuple("<kbd>", OptionalInt.of(5)), tuple("</kbd>", OptionalInt.of(5)));
    }

    @Test
    void aFormulaOnAFenceLineIsNotContent() {
        String markdown = """
                :::note $x$
                Inside $y$
                :::

                After $z$
                """;

        assertThat(unsupported(markdown)).extracting(UnsupportedContent::raw, UnsupportedContent::line)
                .containsExactly(tuple("$y$", OptionalInt.of(2)), tuple("$z$", OptionalInt.of(5)));
    }

    @Test
    void aFormulaAmongTheWordsOnAFenceLineIsShownAndReportedOnThatLine() throws Exception {
        // More than one word after the type: they are the block's first paragraph, so the
        // formula reaches the page, is reported on the opening line, and strict mode refuses.
        String markdown = """
                Intro

                :::callout $x$ shown words
                Body text
                :::
                """;
        MarkdownComposer.Rendered rendered = COMPOSER.render(markdown);

        assertThat(unsupported(markdown)).extracting(UnsupportedContent::raw, UnsupportedContent::line)
                .containsExactly(tuple("$x$", OptionalInt.of(3)));
        assertThatThrownBy(() -> STRICT.render(markdown).toPdfBytes())
                .isInstanceOf(MarkdownDiagnosticsException.class);
        String pdf = pdfText(rendered.toPdfBytes());
        assertThat(pdf).contains("$x$ shown words", "Body text").doesNotContain("callout");
        String docx = docxXml(rendered.toDocxBytes());
        assertThat(docx).contains("shown words", "Body text").doesNotContain("callout");
    }

    @Test
    void oneWordOnAFenceLineIsTheVariantAndIsNotShown() throws Exception {
        String markdown = """
                :::callout $x$
                Body text
                :::
                """;
        MarkdownComposer.Rendered rendered = STRICT.render(markdown);

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).contains("Body text").doesNotContain("$", "callout");
        assertThat(docxXml(rendered.toDocxBytes())).contains("Body text").doesNotContain("$x$", "callout");
    }

    @Test
    void anImageAmongTheWordsOnAFenceLineNamesThatLine() {
        String markdown = """
                Intro

                :::note see ![x](gone.png) here
                ![one](gone.png)
                :::
                """;

        assertThat(unavailable(markdown)).extracting(UnavailableImage::alt, UnavailableImage::line)
                .containsExactly(tuple("x", OptionalInt.of(3)), tuple("one", OptionalInt.of(4)));
    }

    @Test
    void aFenceIndentedAsCodeIsShownAsCodeInPdfAndDocx() throws Exception {
        String markdown = "Intro\n\n    ::: note\n    inside words\n    :::\n\nAfter\n";
        MarkdownComposer.Rendered rendered = STRICT.render(markdown);

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes()).lines().map(String::strip).toList())
                .containsSubsequence("Intro", "::: note", "inside words", ":::", "After");
        String docx = docxXml(rendered.toDocxBytes()).replace('\u00A0', ' '); // code keeps its spaces as no-break ones
        assertThat(docx).contains("::: note", "inside words", ":::");
        assertThat(docx.indexOf("::: note")).isLessThan(docx.indexOf("inside words"));
    }

    @Test
    void aCharacterTheFontLacksAmongTheWordsOnAFenceLineIsReported() {
        MarkdownTheme noFallback = MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .fontFamilies(DefaultFonts.standardFamilies())
                .build();

        List<MissingGlyph> missing = MarkdownComposer.create(noFallback)
                .render(":::note warning Жук here\nBody text\n:::\n").diagnostics().stream()
                .filter(MissingGlyph.class::isInstance).map(MissingGlyph.class::cast).toList();

        assertThat(missing).extracting(MissingGlyph::codePoint).contains((int) 'Ж', (int) 'у', (int) 'к');
        assertThat(missing).allSatisfy(glyph -> assertThat(glyph.excerpt()).contains("Жук here"));
    }

    @Test
    void theWordsOnTheOpeningLineReachACustomRenderersContent() {
        List<List<MarkdownNode>> seen = new ArrayList<>();
        NodeRenderer<CustomBlockNode> chart = (node, host, ctx) -> {
            seen.add(node.content());
            host.addParagraph(p -> p.text("CHART " + node.variant()));
        };
        MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light()).customBlock("chart", chart).build();

        MarkdownComposer.create(theme).render(":::chart bar Sales by month\ndata\n:::\n").toPdfBytes();

        FlexmarkAstMapper mapper = new FlexmarkAstMapper();
        FlexmarkMarkdownParser flexmark = new FlexmarkMarkdownParser();
        assertThat(seen).containsExactly(List.of(
                mapper.map(flexmark.parse("bar Sales by month\n")).blocks().get(0),
                mapper.map(flexmark.parse("data\n")).blocks().get(0)));
    }

    /** Opening lines with text after the type that the block shows. */
    private static final List<String> SHOWN_OPENINGS = List.of(
            "::: note warning Be careful", "::: note Be careful here", "::: tip info Deep words",
            "::: callout warning Check *this* first", ":::note[My title]", ":::note{.cls} more words",
            ":::note:x", ":::note.x", ":::noteé", "::: note ```js x", "::: note ~~~ x", ":::note~~~",
            "::: note [ref]: https://example.com", "::: note - - -", "::: note * * *", ":::note***",
            "::: note - x", "::: note 1. x", "::: note # x", ":::note<b>", "::: note <div> x", ":::note>",
            "::: note > quoted", "::: note | a | b |", "::: note [^1]: note", "::: note     indented code words");

    @Test
    void everyWordAfterTheTypeIsInThePdfAndTheDocx() throws Exception {
        for (String opening : SHOWN_OPENINGS) {
            String rest = opening.replaceFirst("^:::\\s*[A-Za-z0-9][\\w-]*", "");
            String[] words = rest.strip().replace("*this*", "this").split("\\s+");
            MarkdownComposer.Rendered rendered = COMPOSER.render("Intro\n\n" + opening + "\nBody text\n:::\n");

            String pdf = pdfText(rendered.toPdfBytes());
            String docx = docxText(rendered.toDocxBytes());
            assertThat(pdf).as("PDF of %s", opening).contains(words).contains("Body text");
            assertThat(docx).as("DOCX of %s", opening).contains(words).contains("Body text");
        }
    }

    @Test
    void anImageInTextGluedToTheTypeNamesTheOpeningLine() {
        String markdown = """
                Intro

                :::note[see ![x](gone.png)]
                ![one](gone.png)
                :::
                """;

        assertThat(unavailable(markdown)).extracting(UnavailableImage::alt, UnavailableImage::line)
                .containsExactly(tuple("x", OptionalInt.of(3)), tuple("one", OptionalInt.of(4)));
    }

    /** The text of the DOCX body: each {@code w:t} run's text, XML entities read, joined by spaces. */
    private static String docxText(byte[] docx) throws IOException {
        java.util.regex.Matcher run = java.util.regex.Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>")
                .matcher(docxXml(docx));
        StringBuilder text = new StringBuilder();
        while (run.find()) {
            text.append(run.group(1).replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                    .replace("&apos;", "'").replace("&amp;", "&").replace('\u00A0', ' ')).append(' ');
        }
        return text.toString();
    }

    private static String pdfText(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static String docxXml(byte[] docx) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no word/document.xml");
    }

    @Test
    void dollarsOnBothSidesOfAFenceAreNotAFormula() {
        // Each side is its own segment: "$5" and "x$" are money, not one formula across the fence.
        String markdown = """
                Price $5
                :::note
                x$ more
                :::
                """;

        assertThat(unsupported(markdown)).isEmpty();
    }

    @Test
    void aFormulaAfterAnHtmlBlockLeftOpenInsideABlockIsFound() {
        // The HTML block ends at the block's fence, so the formula after it is shown, and found.
        String markdown = """
                :::note
                <div>
                :::
                After $x$
                """;

        assertThat(unsupported(markdown)).extracting(UnsupportedContent::kind, UnsupportedContent::line)
                .containsExactly(
                        tuple(UnsupportedKind.HTML_BLOCK, OptionalInt.of(2)),
                        tuple(UnsupportedKind.FORMULA, OptionalInt.of(4)));
    }

    @Test
    void aFootnoteDefinedInsideABlockNamesItsLine() {
        String markdown = """
                Text[^1]

                :::note

                [^1]: A note with ![pic](gone.png)

                :::
                """;

        assertThat(unavailable(markdown)).containsExactly(
                new UnavailableImage("gone.png", "pic", OptionalInt.of(5)));
    }

    @Test
    void anHtmlBlockLeftOpenInsideABlockEndsAtItsFence() {
        String markdown = """
                :::note
                <div>
                text
                :::

                After <kbd>k</kbd>
                """;

        assertThat(unsupported(markdown)).extracting(UnsupportedContent::kind, UnsupportedContent::line)
                .containsExactly(
                        tuple(UnsupportedKind.HTML_BLOCK, OptionalInt.of(2)),
                        tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(6)),
                        tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(6)));
    }

    @Test
    void anImageInAFootnoteNamesItsLine() {
        String markdown = """
                :::note
                Text[^1]
                :::

                [^1]: A note with ![pic](gone.png)
                """;

        assertThat(unavailable(markdown)).containsExactly(
                new UnavailableImage("gone.png", "pic", OptionalInt.of(5)));
    }

    @Test
    void strictModeRefusesWithTheSameLines() {
        String markdown = """
                :::note

                [ref]: gone.png

                :::

                ![r][ref] then :brokenpng:

                ![later](gone.png)
                """;

        assertThatThrownBy(() -> STRICT.render(markdown))
                .isInstanceOf(MarkdownDiagnosticsException.class)
                .satisfies(e -> assertThat(((MarkdownDiagnosticsException) e).diagnostics())
                        .extracting(MarkdownDiagnostic::message)
                        .containsExactly(
                                "line 7: emoji image not shown: brokenpng (shown as the emoji or as :brokenpng: text)",
                                "line 9: image not shown: gone.png (alt text kept)"));
    }

    @Test
    void withoutCustomBlocksTheFenceLinesAreText() {
        // Off, ::: is ordinary text: the whole document is one parse and the lines are its own.
        MarkdownComposer off = MarkdownComposer.builder().theme(THEME).customBlocks(false).build();
        List<UnavailableImage> found = off.render("""
                :::note ![x](gone.png)
                ![one](gone.png)
                :::
                """).diagnostics().stream()
                .filter(UnavailableImage.class::isInstance).map(UnavailableImage.class::cast).toList();

        assertThat(found).extracting(UnavailableImage::alt, UnavailableImage::line)
                .containsExactly(tuple("x", OptionalInt.of(1)), tuple("one", OptionalInt.of(2)));
    }
}
