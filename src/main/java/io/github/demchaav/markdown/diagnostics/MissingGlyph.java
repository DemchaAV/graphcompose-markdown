package io.github.demchaav.markdown.diagnostics;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * A character the PDF font cannot draw: the PDF and page images show {@code '?'} in its place.
 * DOCX output keeps the character.
 *
 * <p>One diagnostic stands for every occurrence of the same character in the same font face.
 * The source line is not known yet, so {@link #line()} is always empty; {@link #excerpt()}
 * shows the text around the first occurrence.</p>
 *
 * <p>{@link #occurrences()} counts the character in the document's text, before layout: footer
 * text counts once although every page repeats it, and a pair of letters the PDF joins into one
 * glyph (an Arabic lam-alef, say) counts as two.</p>
 *
 * @param codePoint   the Unicode code point that has no glyph
 * @param font        the name of the font face that lacks it, for example {@code Helvetica-Bold};
 *                    for an embedded font, its PostScript name without the subset tag the PDF
 *                    adds (such as {@code ABCDEF+})
 * @param occurrences how many times the document's text holds it in that face, at least 1
 * @param excerpt     the text around the first occurrence, on one line
 */
public record MissingGlyph(int codePoint, String font, int occurrences, String excerpt)
        implements MarkdownDiagnostic {

    /**
     * Validates the components.
     *
     * @throws IllegalArgumentException if {@code codePoint} is not a valid code point or
     *                                  {@code occurrences} is below 1
     * @throws NullPointerException     if {@code font} or {@code excerpt} is {@code null}
     */
    public MissingGlyph {
        if (!Character.isValidCodePoint(codePoint)) {
            throw new IllegalArgumentException("not a code point: " + codePoint);
        }
        Objects.requireNonNull(font, "font");
        if (occurrences < 1) {
            throw new IllegalArgumentException("occurrences must be at least 1: " + occurrences);
        }
        Objects.requireNonNull(excerpt, "excerpt");
    }

    /**
     * Describes the problem, for example
     * {@code font Helvetica has no glyph for U+0416 'Ж': the PDF draws '?' (3 times) near "Жук"}.
     *
     * @return the description
     */
    @Override
    public String message() {
        return "font " + font + " has no glyph for " + Texts.describe(codePoint)
                + ": the PDF draws '?' " + Texts.times(occurrences) + " near \"" + Texts.visible(excerpt) + "\"";
    }

    /**
     * Always empty: line numbers for missing glyphs are not known.
     *
     * @return an empty value
     */
    @Override
    public OptionalInt line() {
        return OptionalInt.empty();
    }
}
