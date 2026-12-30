package io.github.demchaav.markdown.diagnostics;

import io.github.demchaav.markdown.composer.UnsupportedMarkdownException;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class MarkdownDiagnosticTypesTest {

    @Test
    void missingGlyphNamesTheCharacterTheFontAndWhere() {
        MissingGlyph glyph = new MissingGlyph('Ж', "Helvetica-Bold", 3, "Жук");

        assertThat(glyph.message())
                .isEqualTo("font Helvetica-Bold has no glyph for U+0416 'Ж': the PDF draws '?' (3 times) near \"Жук\"");
        assertThat(glyph.line()).isEmpty();
    }

    @Test
    void aCharacterThatDoesNotShowIsWrittenAsItsCodePoint() {
        RemovedCharacter tab = new RemovedCharacter('\t', 1, "a\tb");
        RemovedCharacter privateUse = new RemovedCharacter(0xE000, 2, "logo here");

        assertThat(tab.message()).isEqualTo("U+0009 is removed from the output (1 time) near \"a<U+0009>b\"");
        assertThat(privateUse.message())
                .isEqualTo("U+E000 is removed from the output (2 times) near \"logo<U+E000> here\"");
        assertThat(new MissingGlyph(0x2003, "Helvetica", 1, "a b").message())
                .isEqualTo("font Helvetica has no glyph for U+2003: the PDF draws '?' (1 time) near \"a<U+2003>b\"");
    }

    @Test
    void noBreakSpacesInAnExcerptAreShownAsSpaces() {
        // code blocks are built with no-break spaces
        assertThat(new MissingGlyph('日', "Courier", 1, "日本 code end").message())
                .endsWith("near \"日本 code end\"");
    }

    @Test
    void unsupportedContentCarriesItsLineWhenKnown() {
        UnsupportedContent withLine = new UnsupportedContent(UnsupportedKind.HTML_INLINE, "<u>x</u>", OptionalInt.of(12));
        UnsupportedContent withoutLine = new UnsupportedContent(UnsupportedKind.MERMAID, "flowchart TD\n  A-->B", OptionalInt.empty());

        assertThat(withLine.message()).isEqualTo("line 12: unsupported inline HTML kept as text: \"<u>x</u>\"");
        assertThat(withLine.line()).hasValue(12);
        assertThat(withoutLine.message()).isEqualTo("unsupported Mermaid diagram kept as text: \"flowchart TD   A-->B\"");
        assertThat(withoutLine.line()).isEmpty();
        assertThat(new UnsupportedContent(UnsupportedKind.HTML_BLOCK, "<div>\n</div>\n", OptionalInt.of(1)).message())
                .isEqualTo("line 1: unsupported block HTML kept as text: \"<div> </div>\"");
        assertThat(new UnsupportedContent(UnsupportedKind.FORMULA, "$x$", OptionalInt.of(2)).message())
                .isEqualTo("line 2: unsupported formula kept as text: \"$x$\"");
    }

    @Test
    void anUnavailableImageSaysWhetherItsAltTextOrItsSourceIsShown() {
        assertThat(new UnavailableImage("diagram.png", "Diagram", OptionalInt.of(7)).message())
                .isEqualTo("line 7: image not shown: diagram.png (alt text kept)");
        assertThat(new UnavailableImage("diagram.png", "Diagram", OptionalInt.empty()).message())
                .isEqualTo("image not shown: diagram.png (alt text kept)");
        assertThat(new UnavailableImage("diagram.png", "", OptionalInt.of(2)).message())
                .isEqualTo("line 2: image not shown: diagram.png (no alt text, the source is shown)");
        assertThat(new UnavailableImage("diagram.png", "", OptionalInt.empty()).message())
                .isEqualTo("image not shown: diagram.png (no alt text, the source is shown)");
    }

    @Test
    void anUnavailableEmojiSaysItIsShownAsTheEmojiOrAsItsShortcode() {
        assertThat(new UnavailableImage("rocket", ":rocket:", OptionalInt.of(3)).message())
                .isEqualTo("line 3: emoji image not shown: rocket (shown as the emoji or as :rocket: text)");
        assertThat(new UnavailableImage("rocket", ":rocket:", OptionalInt.empty()).message())
                .isEqualTo("emoji image not shown: rocket (shown as the emoji or as :rocket: text)");
    }

    @Test
    void onlyAnAltTextThatIsTheSourceBetweenColonsReadsAsAnEmoji() {
        // An image written like an emoji's report reads as one, whatever its source looks like;
        // its document shows that alt text, ":rocket.png:" here.
        assertThat(new UnavailableImage("rocket.png", ":rocket.png:", OptionalInt.of(1)).message())
                .isEqualTo("line 1: emoji image not shown: rocket.png (shown as the emoji or as :rocket.png: text)");
        assertThat(new UnavailableImage("img/rocket", ":img/rocket:", OptionalInt.empty()).message())
                .isEqualTo("emoji image not shown: img/rocket (shown as the emoji or as :img/rocket: text)");
        // Any other alt text keeps the image wording.
        assertThat(new UnavailableImage("rocket.png", ":rocket:", OptionalInt.of(1)).message())
                .isEqualTo("line 1: image not shown: rocket.png (alt text kept)");
        assertThat(new UnavailableImage("img/rocket", ":rocket:", OptionalInt.of(1)).message())
                .isEqualTo("line 1: image not shown: img/rocket (alt text kept)");
        assertThat(new UnavailableImage("rocket", "rocket", OptionalInt.of(1)).message())
                .isEqualTo("line 1: image not shown: rocket (alt text kept)");
        assertThat(new UnavailableImage("rocket", ":rocket", OptionalInt.of(1)).message())
                .isEqualTo("line 1: image not shown: rocket (alt text kept)");
        assertThat(new UnavailableImage("", "::", OptionalInt.of(1)).message())
                .isEqualTo("line 1: image not shown:  (alt text kept)");
    }

    @Test
    void aLongRawIsCutWithoutSplittingASurrogatePair() {
        String emoji = "🚀"; // U+1F680, two chars
        String raw = emoji.repeat(70); // 140 chars: a cut at char 57 would fall inside a pair

        String message = new UnsupportedContent(UnsupportedKind.HTML_INLINE, raw, OptionalInt.empty()).message();

        assertThat(message).doesNotContain("<U+D83D>").doesNotContain("<U+DE80>")
                .endsWith("\"" + emoji.repeat(57) + "...\"");
        assertThat(Texts.oneLine(emoji.repeat(60), 60)).isEqualTo(emoji.repeat(60));
        assertThat(Texts.oneLine("a" + emoji.repeat(60), 60)).isEqualTo("a" + emoji.repeat(56) + "...");
        assertThat(Texts.oneLine("x".repeat(61), 60)).isEqualTo("x".repeat(57) + "...");
    }

    @Test
    void aDocxWithoutLayoutQuotesTheReasonOnOneLineCutToEightyCharacters() {
        String tail = "; Word breaks the pages itself, so a heading can end a page and a table row can split";

        assertThat(new DocxLayoutSkipped("Table width 1000.0 exceeds 360.0").message())
                .isEqualTo("DOCX written without page layout: Table width 1000.0 exceeds 360.0" + tail);
        assertThat(new DocxLayoutSkipped("first line\nsecond\r\nthird\r").message())
                .isEqualTo("DOCX written without page layout: first line second third" + tail);
        assertThat(new DocxLayoutSkipped("y".repeat(80)).message())
                .isEqualTo("DOCX written without page layout: " + "y".repeat(80) + tail);
        assertThat(new DocxLayoutSkipped("x".repeat(81)).message())
                .isEqualTo("DOCX written without page layout: " + "x".repeat(77) + "..." + tail);
        assertThat(new DocxLayoutSkipped("Node 'TableNode[2]' too tall").line()).isEmpty();
    }

    @Test
    void clippedContentNamesThePageItsLineAndTheTextItStartsWith() {
        assertThat(new ClippedContent(3, OptionalInt.of(12), "tallRowStart word0 word1").message())
                .isEqualTo("line 12: content cut at the bottom edge of page 3 in the PDF and page images,"
                        + " from the paragraph starting \"tallRowStart word0 word1\"");
        assertThat(new ClippedContent(2, OptionalInt.empty(), "").message())
                .as("no line and no text: neither is named")
                .isEqualTo("content cut at the bottom edge of page 2 in the PDF and page images");
        assertThat(new ClippedContent(1, OptionalInt.empty(), "code\u00A0chip\nnext").message())
                .endsWith("from the paragraph starting \"code chip next\"");
        assertThat(new ClippedContent(1, OptionalInt.empty(), "z".repeat(61)).message())
                .endsWith("\"" + "z".repeat(57) + "...\"");
        assertThat(new ClippedContent(4, OptionalInt.of(9), "x").line()).hasValue(9);
        assertThat(new ClippedContent(4, OptionalInt.of(9), "x").message())
                .as("a cut that is not a table row reads the same").doesNotContain("table row");
    }

    @Test
    void recordsRejectInvalidComponents() {
        assertThatThrownBy(() -> new ClippedContent(0, OptionalInt.empty(), ""))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClippedContent(1, null, "")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new ClippedContent(1, OptionalInt.empty(), null))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new DocxLayoutSkipped(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new MissingGlyph(-1, "Helvetica", 1, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MissingGlyph('a', null, 1, "")).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new MissingGlyph('a', "Helvetica", 0, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MissingGlyph('a', "Helvetica", 1, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new RemovedCharacter(0x110000, 1, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RemovedCharacter('a', 0, "")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RemovedCharacter('a', 1, null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new UnsupportedContent(null, "", OptionalInt.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new UnsupportedContent(UnsupportedKind.FORMULA, null, OptionalInt.empty()))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new UnsupportedContent(UnsupportedKind.FORMULA, "$x$", null))
                .isInstanceOf(NullPointerException.class);
    }

    @Test
    void theExceptionIsAnUnsupportedMarkdownExceptionAndCopiesItsList() {
        List<MarkdownDiagnostic> problems = new ArrayList<>(List.of(
                new MissingGlyph('Ж', "Helvetica", 1, "Ж"), new RemovedCharacter(0xE000, 1, "")));
        MarkdownDiagnosticsException e = new MarkdownDiagnosticsException(problems);
        problems.clear();

        assertThat(e).isInstanceOf(UnsupportedMarkdownException.class);
        assertThat(e.diagnostics()).hasSize(2);
        assertThatThrownBy(() -> e.diagnostics().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThat(e.getMessage()).isEqualTo("strict mode: 2 problems\n"
                + "font Helvetica has no glyph for U+0416 'Ж': the PDF draws '?' (1 time) near \"Ж\"\n"
                + "U+E000 is removed from the output (1 time) near \"<U+E000>\"");
        assertThat(new MarkdownDiagnosticsException(List.of(new RemovedCharacter('\t', 1, "\t"))).getMessage())
                .startsWith("strict mode: 1 problem\n");
    }

    @Test
    void theExceptionMessageListsTwentyProblemsAndCountsTheRest() {
        List<MarkdownDiagnostic> problems = new ArrayList<>();
        for (int i = 0; i < 23; i++) {
            problems.add(new MissingGlyph(0x0410 + i, "Helvetica", 1, "x"));
        }

        String message = new MarkdownDiagnosticsException(problems).getMessage();

        assertThat(message.lines()).hasSize(22);
        assertThat(message.lines().reduce((a, b) -> b)).hasValue("… and 3 more");
    }

    @Test
    void theExceptionRefusesAnEmptyOrNullList() {
        assertThatThrownBy(() -> new MarkdownDiagnosticsException(List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MarkdownDiagnosticsException(null)).isInstanceOf(NullPointerException.class);
    }
}
