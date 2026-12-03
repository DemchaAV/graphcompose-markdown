package io.github.demchaav.markdown.containers;

import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;

import static io.github.demchaav.markdown.containers.Containers.TOLERANCE;
import static io.github.demchaav.markdown.containers.Containers.docx;
import static io.github.demchaav.markdown.containers.Containers.listIndent;
import static io.github.demchaav.markdown.containers.Containers.pdf;
import static io.github.demchaav.markdown.containers.Containers.quoteBar;
import static io.github.demchaav.markdown.containers.Containers.quotePadding;
import static io.github.demchaav.markdown.containers.Containers.textLeft;
import static io.github.demchaav.markdown.containers.Containers.textRight;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A thematic break inside a container is as wide as the container leaves it. Before, the rule
 * was always the page's content width, and the PDF render failed with the rule wider than the
 * list item or the quote. Images had no such failure: the engine already fits an image to its
 * container, so they keep their own code.
 */
class RuleInContainerTest {

    private static final String RULE_IN_LIST = "- Item text\n\n  ***\n\n  After the rule\n";
    private static final String RULE_IN_QUOTE = "> Quoted text\n>\n> ---\n>\n> After the rule\n";

    /** The one horizontal stroke wider than 50 pt: the rule. */
    private static Rectangle2D rule(byte[] pdf) {
        return PdfMarks.read(pdf).strokes.stream()
                .map(PdfMarks.Box::bounds)
                .filter(b -> b.getHeight() < 0.01 && b.getWidth() > 50)
                .reduce((a, b) -> {
                    throw new AssertionError("more than one rule: " + a + " and " + b);
                })
                .orElseThrow(() -> new AssertionError("no rule is drawn"));
    }

    private static void assertRuleFills(byte[] pdf, double left, double right) {
        Rectangle2D rule = rule(pdf);
        assertThat(rule.getMinX()).as("rule left edge").isGreaterThanOrEqualTo(left - TOLERANCE);
        assertThat(rule.getMaxX()).as("rule right edge").isLessThanOrEqualTo(right + TOLERANCE);
        assertThat(rule.getWidth()).as("rule width").isGreaterThanOrEqualTo(right - left - 2);
    }

    /**
     * Where the item's text starts: a list item hangs its later blocks at its text column, one
     * marker width and the marker gap right of the list indent, so that is where its room starts.
     */
    private static double itemText(byte[] pdf, String word) {
        return PdfMarks.read(pdf).find(word).get(0).x();
    }

    @Test
    void ruleInListItemFitsInPdf() {
        byte[] pdf = pdf(RULE_IN_LIST);
        assertThat(itemText(pdf, "Item")).as("the item's text is right of the list indent")
                .isGreaterThan(textLeft() + listIndent());
        assertRuleFills(pdf, itemText(pdf, "Item"), textRight());
    }

    @Test
    void ruleInQuoteFitsInPdf() {
        assertRuleFills(pdf(RULE_IN_QUOTE), textLeft() + quotePadding() + quoteBar(), textRight() - quotePadding());
    }

    @Test
    void ruleAtTheTopLevelKeepsTheContentWidth() {
        Rectangle2D rule = rule(pdf("Before\n\n---\n\nAfter\n"));
        assertThat(rule.getMinX()).isCloseTo(textLeft(), org.assertj.core.data.Offset.offset(0.01));
        assertThat(rule.getWidth()).isCloseTo(Containers.TOKENS.page().contentWidth(),
                org.assertj.core.data.Offset.offset(0.01));
    }

    @Test
    void ruleInAlertFitsInPdf() {
        assertRuleFills(pdf("> [!NOTE]\n> Alert text\n>\n> ---\n>\n> After the rule\n"),
                textLeft() + Containers.calloutPadding(), textRight() - Containers.calloutPadding());
    }

    @Test
    void ruleInSecondLevelListItemFitsInPdf() {
        // The inner list's markers stand at the outer item's text column; the rule hangs at the
        // inner item's text column.
        byte[] pdf = pdf("- Outer\n  - Inner item\n\n    ***\n\n    After the rule\n");
        assertThat(itemText(pdf, "Inner")).as("the inner text is right of the outer text")
                .isGreaterThan(itemText(pdf, "Outer"));
        assertRuleFills(pdf, itemText(pdf, "Inner"), textRight());
    }

    /**
     * A rule too wide for its container kept the engine from laying the document out, and the
     * DOCX was then written without layout: no heading was kept with the next paragraph.
     */
    @Test
    void docxOfARuleInAContainerIsLaidOut() {
        for (String markdown : new String[]{RULE_IN_LIST, RULE_IN_QUOTE}) {
            assertThat(DocxTables.read(docx("# Heading\n\n" + markdown)).count("keepNext"))
                    .as("headings kept with the next paragraph in %s", markdown).isPositive();
        }
    }
}
