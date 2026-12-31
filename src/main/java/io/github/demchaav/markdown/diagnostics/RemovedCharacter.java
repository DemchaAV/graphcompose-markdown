package io.github.demchaav.markdown.diagnostics;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * A character the renderer drops from both PDF and DOCX output without drawing anything in its
 * place: a private-use code point (such as {@code U+E000}), an unassigned code point, a lone
 * surrogate, or a control character such as the bell, {@code U+0007}, or a tab inside a raw HTML
 * block. A tab in Markdown text reads as a space, and a code block expands its tabs, so neither
 * is reported. Line breaks are not reported, and neither are invisible format characters (soft
 * hyphen, zero-width space, byte order mark, joiners, direction marks), whose removal changes
 * nothing a reader sees.
 *
 * <p>One diagnostic stands for every occurrence of the same character. {@link #line()} is
 * always empty; {@link #excerpt()} shows the text around the first occurrence.</p>
 *
 * @param codePoint   the Unicode code point that is removed
 * @param occurrences how many times the document contains it, at least 1
 * @param excerpt     the text around the first occurrence, on one line
 */
public record RemovedCharacter(int codePoint, int occurrences, String excerpt) implements MarkdownDiagnostic {

    /**
     * Validates the components.
     *
     * @throws IllegalArgumentException if {@code codePoint} is not a valid code point or
     *                                  {@code occurrences} is below 1
     * @throws NullPointerException     if {@code excerpt} is {@code null}
     */
    public RemovedCharacter {
        if (!Character.isValidCodePoint(codePoint)) {
            throw new IllegalArgumentException("not a code point: " + codePoint);
        }
        if (occurrences < 1) {
            throw new IllegalArgumentException("occurrences must be at least 1: " + occurrences);
        }
        Objects.requireNonNull(excerpt, "excerpt");
    }

    /**
     * Describes the problem, for example
     * {@code U+E000 is removed from the output (2 times) near "logo<U+E000> here"}.
     *
     * @return the description
     */
    @Override
    public String message() {
        return Texts.describe(codePoint) + " is removed from the output " + Texts.times(occurrences)
                + " near \"" + Texts.visible(excerpt) + "\"";
    }

    /**
     * Always empty: line numbers for removed characters are not known.
     *
     * @return an empty value
     */
    @Override
    public OptionalInt line() {
        return OptionalInt.empty();
    }
}
