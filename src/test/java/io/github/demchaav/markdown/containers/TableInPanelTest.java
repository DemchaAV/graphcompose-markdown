package io.github.demchaav.markdown.containers;

import org.junit.jupiter.api.Test;

import static io.github.demchaav.markdown.containers.Containers.TABLE;
import static io.github.demchaav.markdown.containers.Containers.assertDocxTableFits;
import static io.github.demchaav.markdown.containers.Containers.assertPdfTableFills;
import static io.github.demchaav.markdown.containers.Containers.calloutPadding;
import static io.github.demchaav.markdown.containers.Containers.docx;
import static io.github.demchaav.markdown.containers.Containers.listIndent;
import static io.github.demchaav.markdown.containers.Containers.nest;
import static io.github.demchaav.markdown.containers.Containers.pdf;
import static io.github.demchaav.markdown.containers.Containers.textLeft;
import static io.github.demchaav.markdown.containers.Containers.textRight;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A table inside a GitHub alert or a {@code :::} custom block stays inside the panel's padding.
 * The accent bar is drawn over the left padding and takes no width of its own, so the table
 * starts exactly one padding in. Three levels deep: an alert inside a list item.
 */
class TableInPanelTest {

    private static final String ALERT = "> [!NOTE]\n> Alert text.\n>\n" + nest(TABLE, "> ");
    private static final String CUSTOM_BLOCK = ":::info\nCustom block text.\n\n" + TABLE + ":::\n";
    private static final String ALERT_IN_LIST = "- An item\n\n" + nest(ALERT, "  ");

    @Test
    void tableInAlertFitsInPdf() {
        assertPdfTableFills(pdf(ALERT), textLeft() + calloutPadding(), textRight() - calloutPadding());
    }

    @Test
    void tableInAlertFitsInDocx() {
        assertDocxTableFits(docx(ALERT), 0);
    }

    @Test
    void tableInCustomBlockFitsInPdf() {
        assertPdfTableFills(pdf(CUSTOM_BLOCK), textLeft() + calloutPadding(), textRight() - calloutPadding());
    }

    @Test
    void tableInCustomBlockFitsInDocx() {
        assertDocxTableFits(docx(CUSTOM_BLOCK), 0);
    }

    @Test
    void tableInAlertInListItemFitsInPdf() {
        // The alert hangs at the item's text column (where "An item" starts), not at the list
        // indent under the marker; the table is one panel padding in from there.
        byte[] pdf = pdf(ALERT_IN_LIST);
        double itemText = PdfMarks.read(pdf).find("An item").get(0).x();
        assertThat(itemText).as("the item's text is right of the list indent").isGreaterThan(textLeft() + listIndent());
        assertPdfTableFills(pdf, itemText + calloutPadding(), textRight() - calloutPadding());
    }

    @Test
    void tableInAlertInListItemFitsInDocx() {
        assertDocxTableFits(docx(ALERT_IN_LIST), 0);
    }
}
