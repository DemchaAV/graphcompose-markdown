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

        assertThat(withLine.message()).isEqualTo("line 12: unsupported HTML_INLINE kept as text: \"<u>x</u>\"");
        assertThat(withLine.line()).hasValue(12);
        assertThat(withoutLine.message()).isEqualTo("unsupported MERMAID kept as text: \"flowchart TD   A-->B\"");
        assertThat(withoutLine.line()).isEmpty();
    }

    @Test
    void recordsRejectInvalidComponents() {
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
