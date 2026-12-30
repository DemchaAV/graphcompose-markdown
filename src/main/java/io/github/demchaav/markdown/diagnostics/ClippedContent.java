package io.github.demchaav.markdown.diagnostics;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * Content that runs past the bottom edge of a page, which the PDF and page images cut off.
 *
 * <p>A table row taller than a page is laid out whole on a page of its own, and what does not fit
 * on that page is not drawn: the end of its tallest cell, and any cell text centred below the
 * edge. One diagnostic stands for one cut row; a row whose text all fits but whose bottom padding
 * runs past the edge is one too, as its bottom border is cut. Anything else the layout places past
 * the bottom edge is reported the same way, one diagnostic per element and page.</p>
 *
 * <p>It concerns the PDF and page images only. A DOCX keeps the whole row and leaves Word free to
 * continue it on the next page, so DOCX output is not refused for it. {@code Rendered.diagnostics()}
 * lists it whatever the output, as it lists a {@link MissingGlyph}: a caller that writes only DOCX
 * can pass it over. In strict mode PDF and page-image output throw a
 * {@link MarkdownDiagnosticsException} instead, before anything is written.</p>
 *
 * <p>The line is that of the cut row in the Markdown source, in a quote, a list, a footnote or a
 * {@code :::} block as at the top level. When the layout holds the row's table but not its rows as
 * the source counts them, it is the line the table starts on. It is empty when the layout's tables
 * cannot be matched to the source's: for a document built as a model, which has no source, for
 * content that is not in a table, and when a custom renderer lays out more or fewer tables than
 * the document holds, or tables with other numbers of columns. Tables are matched by their order,
 * number, columns and rows: a custom renderer that keeps those but reorders the rows of a table,
 * or swaps two tables of the same shape, can make the line name the wrong row.</p>
 *
 * @param page    the 1-based page whose bottom edge cuts the content
 * @param line    the 1-based source line of the cut row, else of its table, or empty when neither
 *                is known
 * @param excerpt the first words of the first paragraph that runs past the edge (its start may
 *                still show on the page), so a reader can find it; empty when no cut paragraph
 *                holds text, such as a row cut only in its bottom padding
 */
public record ClippedContent(int page, OptionalInt line, String excerpt) implements MarkdownDiagnostic {

    /** The longest excerpt the message quotes, in code points. */
    private static final int EXCERPT_LIMIT = 60;

    /**
     * Validates the components.
     *
     * @throws IllegalArgumentException if {@code page} is below 1
     * @throws NullPointerException     if {@code line} or {@code excerpt} is {@code null}
     */
    public ClippedContent {
        if (page < 1) {
            throw new IllegalArgumentException("page must be at least 1: " + page);
        }
        Objects.requireNonNull(line, "line");
        Objects.requireNonNull(excerpt, "excerpt");
    }

    /**
     * Describes the problem, for example {@code line 12: content cut at the bottom edge of page 3
     * in the PDF and page images, from the paragraph starting "The first words"}. Without an
     * excerpt the message ends after the page images; without a line it has no {@code line}
     * prefix.
     *
     * @return the description
     */
    @Override
    public String message() {
        String where = line.isPresent() ? "line " + line.getAsInt() + ": " : "";
        String text = Texts.visible(Texts.oneLine(excerpt, EXCERPT_LIMIT));
        String from = text.isEmpty() ? "" : ", from the paragraph starting \"" + text + "\"";
        return where + "content cut at the bottom edge of page " + page + " in the PDF and page images" + from;
    }
}
