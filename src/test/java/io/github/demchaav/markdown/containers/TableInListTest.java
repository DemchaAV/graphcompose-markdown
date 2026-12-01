package io.github.demchaav.markdown.containers;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

import static io.github.demchaav.markdown.containers.Containers.TABLE;
import static io.github.demchaav.markdown.containers.Containers.assertDocxTableFits;
import static io.github.demchaav.markdown.containers.Containers.assertPdfTableFills;
import static io.github.demchaav.markdown.containers.Containers.docx;
import static io.github.demchaav.markdown.containers.Containers.listIndent;
import static io.github.demchaav.markdown.containers.Containers.nest;
import static io.github.demchaav.markdown.containers.Containers.pdf;
import static io.github.demchaav.markdown.containers.Containers.textLeft;
import static io.github.demchaav.markdown.containers.Containers.textRight;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A table inside a list item is as wide as the item leaves it: it starts at the item's indent
 * and ends at the right edge of the text area, at every nesting depth, in PDF and DOCX. Before,
 * it was sized to the page, so the PDF render failed and the DOCX table ran past the margin.
 */
class TableInListTest {

    /** A table in a bulleted item {@code depth} levels deep (1 is a top-level list). */
    private static String tableInBullets(int depth) {
        StringBuilder markdown = new StringBuilder();
        for (int level = 0; level < depth; level++) {
            markdown.append("  ".repeat(level)).append("- level ").append(level + 1).append('\n');
        }
        return markdown.append('\n').append(nest(TABLE, "  ".repeat(depth))).toString();
    }

    @ParameterizedTest(name = "depth {0}")
    @ValueSource(ints = {1, 2, 3})
    void tableInBulletedItemFitsTheItemInPdf(int depth) {
        assertPdfTableFills(pdf(tableInBullets(depth)), textLeft() + listIndent() * depth, textRight());
    }

    @ParameterizedTest(name = "depth {0}")
    @ValueSource(ints = {1, 2, 3})
    void tableInBulletedItemFitsTheItemInDocx(int depth) {
        assertDocxTableFits(docx(tableInBullets(depth)), (int) Math.round(listIndent() * depth * 20));
    }

    /** The shape of the benchmark's section 9: a numbered item holding a nested list, then a table. */
    private static final String NUMBERED = "1. **Document generation**\n\n"
            + "   - Initialize the rendering engine.\n"
            + "   - Register the required fonts.\n\n"
            + nest(TABLE, "   ");

    @Test
    void tableAfterANestedListInANumberedItemFitsInPdf() {
        assertPdfTableFills(pdf(NUMBERED), textLeft() + listIndent(), textRight());
    }

    @Test
    void tableAfterANestedListInANumberedItemFitsInDocx() {
        assertDocxTableFits(docx(NUMBERED), (int) Math.round(listIndent() * 20));
    }

    /**
     * A table too wide for its item kept the engine from laying out the document, and the DOCX
     * was then written without the properties the layout adds: no heading kept with the next
     * paragraph, no table row kept on one page.
     */
    @Test
    void docxKeepsHeadingsWithNextAndRowsWholeWhenATableIsInAList() {
        DocxTables tables = DocxTables.read(docx("# Heading\n\n" + NUMBERED));
        assertThat(tables.count("keepNext")).as("headings kept with the next paragraph").isPositive();
        assertThat(tables.count("cantSplit")).as("table rows kept on one page").isEqualTo(2);
    }
}
