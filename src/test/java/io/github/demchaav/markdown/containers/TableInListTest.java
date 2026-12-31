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
 * A table inside a list item is as wide as the item leaves it: it starts at the item's text column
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

    /**
     * Where the item holding {@code word} starts its text, in PDF points. A list item hangs its
     * later blocks at its text column (one marker width and the marker gap right of where its
     * marker stands), and a nested list sets its markers at its parent's text column, so this,
     * not a multiple of the list indent, is where the item's room starts.
     */
    private static double itemText(String markdown, String word) {
        return PdfMarks.read(pdf(markdown)).find(word).get(0).x();
    }

    /** The same column in the DOCX, in twips from the text area's left edge. */
    private static int itemTextTwips(String markdown, String word) {
        return (int) Math.round((itemText(markdown, word) - textLeft()) * 20);
    }

    @ParameterizedTest(name = "depth {0}")
    @ValueSource(ints = {1, 2, 3})
    void tableInBulletedItemFitsTheItemInPdf(int depth) {
        String markdown = tableInBullets(depth);
        double text = itemText(markdown, "level " + depth);
        assertThat(text).as("the item's text is right of the first list indent").isGreaterThan(textLeft() + listIndent());
        assertPdfTableFills(pdf(markdown), text, textRight());
    }

    /**
     * A bulleted list is a Word list in the DOCX, whose levels Word indents a little unlike the
     * PDF's, so the table is held to the item's text column in the DOCX itself.
     */
    @ParameterizedTest(name = "depth {0}")
    @ValueSource(ints = {1, 2, 3})
    void tableInBulletedItemFitsTheItemInDocx(int depth) {
        String markdown = tableInBullets(depth);
        byte[] docx = docx(markdown);
        assertDocxTableFits(docx, docxItemTextTwips(docx, "level " + depth));
    }

    /** The left indent of the DOCX paragraph that holds {@code text}: where its text starts, in twips. */
    private static int docxItemTextTwips(byte[] docx, String text) {
        String xml = null;
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(docx))) {
            for (var entry = zip.getNextEntry(); entry != null && xml == null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    xml = new String(zip.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        assertThat(xml).as("word/document.xml").isNotNull();
        java.util.regex.Matcher paragraph = java.util.regex.Pattern.compile("<w:p[ >].*?</w:p>",
                java.util.regex.Pattern.DOTALL).matcher(xml);
        while (paragraph.find()) {
            if (paragraph.group().contains(">" + text + "<")) {
                java.util.regex.Matcher left = java.util.regex.Pattern.compile("<w:ind [^>]*?w:left=\"(\\d+)\"")
                        .matcher(paragraph.group());
                assertThat(left.find()).as("the indent of " + text).isTrue();
                return Integer.parseInt(left.group(1));
            }
        }
        throw new AssertionError("no paragraph holds " + text);
    }

    /** The shape of the benchmark's section 9: a numbered item holding a nested list, then a table. */
    private static final String NUMBERED = "1. **Document generation**\n\n"
            + "   - Initialize the rendering engine.\n"
            + "   - Register the required fonts.\n\n"
            + nest(TABLE, "   ");

    @Test
    void tableAfterANestedListInANumberedItemFitsInPdf() {
        assertPdfTableFills(pdf(NUMBERED), itemText(NUMBERED, "Document"), textRight());
    }

    @Test
    void tableAfterANestedListInANumberedItemFitsInDocx() {
        assertDocxTableFits(docx(NUMBERED), itemTextTwips(NUMBERED, "Document"));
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
