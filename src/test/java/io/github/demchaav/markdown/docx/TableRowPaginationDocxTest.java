package io.github.demchaav.markdown.docx;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In the DOCX, a table row that fits on a page is marked keep-together ({@code w:cantSplit}),
 * so Word moves it to the next page whole instead of splitting it across two; the same holds for
 * a short code block, quote or alert, each of which is written as a one-row table. A block taller
 * than a page is not marked, so Word may continue it on the next page.
 *
 * <p>Word paginates the DOCX itself, so these properties are what keeps rows whole there; the
 * engine sets them from its own layout. The last test pins that a block taller than a page is
 * left free to split, so the checks above cannot pass on a document marked keep-together
 * everywhere. The long blocks are sized well beyond a page (the 60-row table runs over three PDF
 * pages); that each still crosses a page break is read from the PDF of the same Markdown, so a
 * theme or page change that made one fit on a page would fail the test.</p>
 *
 * <p>Not covered: a single table row taller than a page. With GraphCompose 2.5.5 such a row fails
 * the PDF layout, and the DOCX is then written without layout and without any keep property, a
 * limit of the engine that these tests do not pin; {@link DocxLayoutSkippedTest} pins that the
 * library reports it.</p>
 */
class TableRowPaginationDocxTest {

    private static final int LONG_TABLE_ROWS = 60;
    private static final int TALL_CODE_LINES = 120;
    private static final int TALL_QUOTE_PARAGRAPHS = 60;

    private static DocxBody docx;
    private static List<String> pdfPages;

    @BeforeAll
    static void render() {
        StringBuilder md = new StringBuilder("# Rows\n\n");
        md.append("| Key | Description |\n|---|---|\n");
        for (int row = 1; row <= 3; row++) {
            md.append("| wrapRow").append(row).append(" | wrapStart").append(row)
                    .append(" a description long enough to wrap onto several lines of its cell, so the row")
                    .append(" is several lines high and a page break could fall inside it. wrapEnd")
                    .append(row).append(" |\n");
        }
        md.append("\nBetween the tables.\n\n| Key | Value |\n|---|---|\n");
        for (int row = 1; row <= LONG_TABLE_ROWS; row++) {
            md.append("| longRow").append(row).append(" | value ").append(row).append(" |\n");
        }
        md.append("\n```java\nshortCodeLine1 = 1;\nshortCodeLine2 = 2;\nshortCodeLine3 = 3;\n```\n\n")
                .append("> shortQuoteFirst words of a short quote.\n>\n> shortQuoteLast words.\n\n")
                .append("> [!WARNING]\n> shortAlertFirst words of a short alert.\n\n")
                .append("```java\n");
        for (int line = 1; line <= TALL_CODE_LINES; line++) {
            md.append(String.format("tallCode%03d = value;\n", line));
        }
        md.append("```\n\n");
        for (int paragraph = 1; paragraph <= TALL_QUOTE_PARAGRAPHS; paragraph++) {
            md.append(String.format("> tallQuote%02d a paragraph of the quote.\n>\n", paragraph));
        }
        md.append("\nThe end.\n");
        MarkdownComposer.Rendered rendered = MarkdownComposer.builder().build().render(md.toString());
        docx = DocxBody.read(rendered.toDocxBytes());
        pdfPages = pdfPageTexts(rendered.toPdfBytes());
    }

    private static List<String> pdfPageTexts(byte[] pdf) {
        List<String> pages = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper();
            for (int page = 1; page <= document.getNumberOfPages(); page++) {
                stripper.setStartPage(page);
                stripper.setEndPage(page);
                pages.add(stripper.getText(document));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return pages;
    }

    /** The 1-based PDF page that holds {@code text}; fails when none does. */
    private static int pdfPage(String text) {
        for (int page = 0; page < pdfPages.size(); page++) {
            if (pdfPages.get(page).contains(text)) {
                return page + 1;
            }
        }
        throw new AssertionError("on no PDF page: " + text);
    }

    /** Checks the fixture's premise on the PDF of the same Markdown: the block crosses a page break. */
    private static void assertCrossesAPageBreak(String first, String last) {
        assertThat(pdfPage(last)).as("%s and %s are on different PDF pages", first, last)
                .isGreaterThan(pdfPage(first));
    }

    /** The top-level table that holds {@code text}: the one whose rows Word paginates. */
    private static Element tableHolding(String text) {
        return docx.blocks().stream()
                .filter(b -> DocxBody.isTable(b) && DocxBody.text(b).contains(text))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no table holds: " + text));
    }

    /** The one row of the top-level one-row table that a panel holding {@code text} is written as. */
    private static Element panelRow(String text) {
        List<Element> rows = DocxBody.rows(tableHolding(text));
        assertThat(rows).as("the panel holding %s is a one-row table", text).hasSize(1);
        return rows.get(0);
    }

    @Test
    void everyRowOfATableIsKeptTogether() {
        List<Element> rows = DocxBody.rows(tableHolding("wrapRow1"));

        assertThat(rows).as("the header row and the three body rows").hasSize(4);
        assertThat(rows).as("every row is kept on one page").allMatch(DocxBody::cantSplit);
    }

    /**
     * A table taller than a page stays one table of whole rows: Word breaks it between rows,
     * never inside one.
     */
    @Test
    void aTableTallerThanAPageStaysOneTableOfWholeRows() {
        assertCrossesAPageBreak("longRow1", "longRow" + LONG_TABLE_ROWS);
        List<Element> rows = DocxBody.rows(tableHolding("longRow1"));

        assertThat(rows).as("the header row and every body row, in one table").hasSize(LONG_TABLE_ROWS + 1);
        assertThat(rows).as("every row is kept on one page").allMatch(DocxBody::cantSplit);
    }

    @Test
    void shortPanelsAreKeptTogether() {
        for (String first : List.of("shortCodeLine1", "shortQuoteFirst", "shortAlertFirst")) {
            assertThat(DocxBody.cantSplit(panelRow(first))).as("the panel holding %s is kept on one page", first)
                    .isTrue();
        }
        assertThat(DocxBody.text(panelRow("shortCodeLine1"))).contains("shortCodeLine3");
        assertThat(DocxBody.text(panelRow("shortQuoteFirst"))).contains("shortQuoteLast");
    }

    /**
     * A code block or a quote taller than a page is one row that Word must be free to continue
     * on the next page: marking it keep-together would ask for the impossible.
     */
    @Test
    void aBlockTallerThanAPageIsFreeToContinue() {
        assertCrossesAPageBreak("tallCode001", String.format("tallCode%03d", TALL_CODE_LINES));
        assertCrossesAPageBreak("tallQuote01", String.format("tallQuote%02d", TALL_QUOTE_PARAGRAPHS));
        Element code = panelRow("tallCode001");
        Element quote = panelRow("tallQuote01");

        assertThat(DocxBody.cantSplit(code)).as("the tall code block may split").isFalse();
        assertThat(DocxBody.cantSplit(quote)).as("the tall quote may split").isFalse();
        assertThat(DocxBody.text(code)).as("the tall code block keeps its last line in the same row")
                .contains(String.format("tallCode%03d", TALL_CODE_LINES));
        assertThat(DocxBody.paragraphCount(code)).as("a paragraph for every code line")
                .isGreaterThanOrEqualTo(TALL_CODE_LINES);
        assertThat(DocxBody.text(quote)).as("the tall quote keeps its last paragraph in the same row")
                .contains(String.format("tallQuote%02d", TALL_QUOTE_PARAGRAPHS));
    }
}
