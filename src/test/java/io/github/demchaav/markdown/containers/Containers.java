package io.github.demchaav.markdown.containers;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;

import java.awt.geom.Rectangle2D;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Shared fixtures for the container tests: the default light theme, a two-column table whose
 * header words mark its cells, and the geometry checks. Positions are in PDF points; the
 * tolerance is half a point.
 */
final class Containers {

    static final MarkdownTheme THEME = DefaultMarkdownTheme.light();
    static final MarkdownTokens TOKENS = THEME.tokens();
    static final double TOLERANCE = 0.5;

    /** A two-column table; {@code HDRA} is in its first cell and {@code HDRZ} in its last header cell. */
    static final String TABLE = """
            | HDRA | HDRZ |
            |---|---|
            | cell one | cell two |
            """;

    private Containers() {
    }

    static MarkdownComposer composer(MarkdownTheme theme) {
        return MarkdownComposer.builder().theme(theme).customBlocks(true).build();
    }

    static byte[] pdf(String markdown) {
        return composer(THEME).render(markdown).toPdfBytes();
    }

    static byte[] docx(String markdown) {
        return composer(THEME).render(markdown).toDocxBytes();
    }

    /** Every line of {@code text} with {@code prefix} in front, as Markdown nests a block. */
    static String nest(String text, String prefix) {
        StringBuilder out = new StringBuilder();
        for (String line : text.stripTrailing().split("\n", -1)) {
            out.append(line.isEmpty() ? prefix.stripTrailing() : prefix + line).append('\n');
        }
        return out.toString();
    }

    /** The left edge of the page's text area, where the engine lays out top-level blocks. */
    static double textLeft() {
        return TOKENS.page().margin().left();
    }

    /** The right edge of the page's text area. */
    static double textRight() {
        return TOKENS.page().pageSize().width() - TOKENS.page().margin().right();
    }

    static double listIndent() {
        return TOKENS.spacing().listIndent();
    }

    static double quotePadding() {
        return TOKENS.spacing().quotePadding();
    }

    static double quoteBar() {
        return TOKENS.spacing().quoteAccentWidth();
    }

    static double calloutPadding() {
        return TOKENS.spacing().calloutPadding();
    }

    /** The table drawn around the header cell holding {@code word}: its cell fills and borders. */
    static Rectangle2D pdfTable(PdfMarks marks, String word) {
        List<PdfMarks.Glyph> found = marks.find(word);
        assertThat(found).as("the table cell %s is drawn", word).isNotNull();
        Rectangle2D table = marks.rowAround(found.get(0));
        assertThat(table).as("the cell %s has a background", word).isNotNull();
        return table;
    }

    /**
     * The table sits inside the area from {@code left} to {@code right} and fills it: it is
     * neither wider than the area nor narrowed by more than the table's own border allowance
     * and the theme's safety inset (3 pt together, 4 pt with the border strokes).
     */
    static void assertPdfTableFills(byte[] pdf, double left, double right) {
        Rectangle2D table = pdfTable(PdfMarks.read(pdf), "HDRA");
        assertThat(table.getMinX()).as("table left edge").isGreaterThanOrEqualTo(left - TOLERANCE);
        assertThat(table.getMaxX()).as("table right edge").isLessThanOrEqualTo(right + TOLERANCE);
        assertThat(table.getWidth()).as("table width").isGreaterThanOrEqualTo(right - left - 4);
    }

    /**
     * In DOCX the table and the body-level block around it stay inside the text area, a nested
     * table stays inside its panel cell, and the table fills the room it has to within 10 pt.
     * The DOCX writer sizes a panel cell from its content and rounds its padding, so the room
     * is looser than in PDF; 10 pt still catches a container inset subtracted twice (the list
     * indent alone is 18 pt).
     *
     * @param expectedStart for a table directly in the body, where the container's content
     *                      starts (twips); a nested table is held to its panel cell instead
     */
    static void assertDocxTableFits(byte[] docx, int expectedStart) {
        DocxTables tables = DocxTables.read(docx);
        DocxTables.Placement table = tables.tableWith("HDRA");
        DocxTables.Placement outer = tables.outermostTableWith("HDRA");
        assertThat(table).as("the table is in the DOCX").isNotNull();
        int tolerance = (int) Math.round(TOLERANCE * 20);
        assertThat(outer.end()).as("body-level block right edge (twips)").isLessThanOrEqualTo(outer.areaEnd() + tolerance);
        assertThat(outer.start()).as("body-level block left edge (twips)").isGreaterThanOrEqualTo(-tolerance);
        assertThat(table.start()).as("table left edge (twips)")
                .isGreaterThanOrEqualTo((table.nested() ? table.areaStart() : expectedStart) - tolerance);
        assertThat(table.end()).as("table right edge (twips)").isLessThanOrEqualTo(table.areaEnd() + tolerance);
        assertThat(table.end()).as("table fills its room (twips)").isGreaterThanOrEqualTo(table.areaEnd() - 200);
    }
}
