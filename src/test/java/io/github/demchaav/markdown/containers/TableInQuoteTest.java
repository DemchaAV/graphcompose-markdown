package io.github.demchaav.markdown.containers;

import org.junit.jupiter.api.Test;

import static io.github.demchaav.markdown.containers.Containers.TABLE;
import static io.github.demchaav.markdown.containers.Containers.assertDocxTableFits;
import static io.github.demchaav.markdown.containers.Containers.assertPdfTableFills;
import static io.github.demchaav.markdown.containers.Containers.docx;
import static io.github.demchaav.markdown.containers.Containers.listIndent;
import static io.github.demchaav.markdown.containers.Containers.nest;
import static io.github.demchaav.markdown.containers.Containers.pdf;
import static io.github.demchaav.markdown.containers.Containers.quoteBar;
import static io.github.demchaav.markdown.containers.Containers.quotePadding;
import static io.github.demchaav.markdown.containers.Containers.textLeft;
import static io.github.demchaav.markdown.containers.Containers.textRight;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A table inside a blockquote stays inside the quote's padding and accent bar: in one quote, in
 * a quote nested in another, and in a list inside a quote. Before, the PDF render failed and the
 * DOCX table was wider than the quote's cell.
 */
class TableInQuoteTest {

    private static final String QUOTE = "> Quoted text.\n>\n" + nest(TABLE, "> ");
    private static final String NESTED = "> Outer quote.\n>\n> > Inner quote.\n> >\n" + nest(TABLE, "> > ");
    private static final String LIST_IN_QUOTE = "> - An item in a quote\n>\n" + nest(TABLE, ">   ");

    /** How far a quote moves its content in from the left: padding and the accent bar. */
    private static double quoteLeft() {
        return quotePadding() + quoteBar();
    }

    @Test
    void tableInQuoteFitsInPdf() {
        assertPdfTableFills(pdf(QUOTE), textLeft() + quoteLeft(), textRight() - quotePadding());
    }

    @Test
    void tableInQuoteFitsInDocx() {
        assertDocxTableFits(docx(QUOTE), 0);
    }

    @Test
    void tableInNestedQuoteFitsInPdf() {
        assertPdfTableFills(pdf(NESTED), textLeft() + 2 * quoteLeft(), textRight() - 2 * quotePadding());
    }

    @Test
    void tableInNestedQuoteFitsInDocx() {
        assertDocxTableFits(docx(NESTED), 0);
    }

    @Test
    void tableInListInQuoteFitsInPdf() {
        // The table hangs at the item's text column (where "An item" starts), not at the list
        // indent under the marker.
        byte[] pdf = pdf(LIST_IN_QUOTE);
        double itemText = PdfMarks.read(pdf).find("An item").get(0).x();
        assertThat(itemText).as("the item's text is right of the list indent")
                .isGreaterThan(textLeft() + quoteLeft() + listIndent());
        assertPdfTableFills(pdf, itemText, textRight() - quotePadding());
    }

    @Test
    void tableInListInQuoteFitsInDocx() {
        assertDocxTableFits(docx(LIST_IN_QUOTE), 0);
    }
}
