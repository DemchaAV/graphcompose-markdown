package io.github.demchaav.markdown.containers;

import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;

import static io.github.demchaav.markdown.containers.Containers.TABLE;
import static io.github.demchaav.markdown.containers.Containers.TOKENS;
import static io.github.demchaav.markdown.containers.Containers.docx;
import static io.github.demchaav.markdown.containers.Containers.pdf;
import static io.github.demchaav.markdown.containers.Containers.textLeft;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A table outside any container keeps the width it had before containers passed their width
 * down: the theme's content width less two points, from the left margin, in PDF and DOCX.
 */
class TopLevelTableWidthTest {

    private static final double WIDTH = TOKENS.page().contentWidth() - 2;

    @Test
    void topLevelTableKeepsItsPdfWidth() {
        Rectangle2D table = Containers.pdfTable(PdfMarks.read(pdf("Text.\n\n" + TABLE)), "HDRA");
        assertThat(table.getMinX()).isCloseTo(textLeft(), Offset.offset(0.01));
        assertThat(table.getWidth()).isCloseTo(WIDTH, Offset.offset(0.01));
    }

    /**
     * 25 columns of about 19 pt each still hold the theme's 6 pt padding on both sides, which is
     * all the engine needs, so the cells keep their full padding: the first header text starts
     * one padding after the table's left edge.
     */
    @Test
    void manyColumnsThatFitKeepTheFullCellPadding() {
        String table = "| HDRA |" + " x |".repeat(24) + "\n" + "|---".repeat(25) + "|\n";
        PdfMarks marks = PdfMarks.read(pdf(table));
        assertThat(marks.find("HDRA").get(0).x())
                .isCloseTo(textLeft() + TOKENS.spacing().tableCellPadding(), Offset.offset(0.01));
    }

    /**
     * 41 columns are narrower than the padding on both sides, which the engine refused for a
     * fixed column, so this table failed the render before. The side padding now gives way and
     * every column is drawn, at the same table width.
     */
    @Test
    void moreColumnsThanThePaddingAllowsStillRender() {
        String table = "| HDRA |" + " x |".repeat(39) + " HDRZ |\n" + "|---".repeat(41) + "|\n";
        PdfMarks marks = PdfMarks.read(pdf(table));
        assertThat(marks.text()).isEqualTo("HDRA" + "x".repeat(39) + "HDRZ");
        assertThat(Containers.pdfTable(marks, "HDRA").getWidth()).isCloseTo(WIDTH, Offset.offset(0.01));
    }

    @Test
    void topLevelTableKeepsItsDocxWidth() {
        DocxTables.Placement table = DocxTables.read(docx("Text.\n\n" + TABLE)).tableWith("HDRA");
        assertThat(table.nested()).isFalse();
        assertThat(table.width()).isEqualTo((int) Math.round(WIDTH * 20));
    }
}
