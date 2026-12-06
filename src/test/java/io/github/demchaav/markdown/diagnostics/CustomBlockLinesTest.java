package io.github.demchaav.markdown.diagnostics;

import io.github.demchaav.markdown.composer.MarkdownComposer;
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
    void aFormulaOnAFenceLineIsNotShownSoItIsNotReportedOrRefused() throws Exception {
        // The fence line gives the block its type and variant only: the variant picks the accent
        // colour, the rest of the line is dropped. Nothing of it reaches the page.
        String markdown = """
                :::callout $x$ hidden words
                Body text
                :::
                """;
        MarkdownComposer.Rendered rendered = STRICT.render(markdown);

        assertThat(rendered.diagnostics()).isEmpty();
        String pdf;
        try (PDDocument document = Loader.loadPDF(rendered.toPdfBytes())) {
            pdf = new PDFTextStripper().getText(document);
        }
        assertThat(pdf).contains("Body text").doesNotContain("$", "x$", "hidden", "words", "callout");
        String docx = docxXml(rendered.toDocxBytes());
        assertThat(docx).contains("Body text").doesNotContain("$x$", "hidden", "words", "callout");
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
