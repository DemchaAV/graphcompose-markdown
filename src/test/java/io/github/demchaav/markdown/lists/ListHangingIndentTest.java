package io.github.demchaav.markdown.lists;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.w3c.dom.Element;

import java.awt.geom.Rectangle2D;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

/**
 * A list item's text has one left edge. The lines it wraps onto, the lines it continues on the
 * next page, and the blocks after its first paragraph (paragraph, code, quote, table) start
 * where the item's text starts; items numbered 1, 10 and 100, bullets and checkboxes of one
 * list share that edge; three levels each hang at their own text. Within half a point in PDF
 * (glyph and fill positions) and in DOCX (the paragraph's indent and tab, which Word lays out),
 * with one exception: the levels of a nested bulleted Word list start their text where its text
 * bullets leave it, 0.5, 2.7 and 4.2 pt right of the PDF's drawn bullets, as pinned below.
 * Before, every wrapped line and later block started under the marker, 9 to 27 pt left of the
 * text, and items 9 and 10 of one list started their text 6 pt apart.
 */
class ListHangingIndentTest {

    static final double TOLERANCE = 0.5;

    static final MarkdownTheme THEME = DefaultMarkdownTheme.light();

    static final String FILL = "lorem ipsum dolor sit amet consectetur adipiscing elit sed do eiusmod tempor "
            + "incididunt ut labore et dolore magna aliqua ut enim ad minim veniam quis nostrud exercitation "
            + "ullamco laboris nisi ut aliquip ex ea commodo consequat";

    /** Items 1 to 10 of one list, the tenth with every kind of later block; then items 99 and 100. */
    static final String ORDERED = """
            1. ONEWORD %1$s
            2. two
            3. three
            4. four
            5. five
            6. six
            7. seven
            8. eight
            9. NINEWORD %1$s
            10. TENWORD %1$s

                TENPARA %1$s

                ```
                TENCODE = 1
                ```

                > TENQUOTE quoted text

                | TENTABLE | b |
                |---|---|
                | c | d |

            Between.

            99. NINETYNINE %1$s
            100. HUNDREDWORD %1$s

                 HUNDREDPARA %1$s
            """.formatted(FILL);

    /** A bullet and a task in one list. */
    static final String UNORDERED = """
            - BULLETWORD %1$s

              BULLETPARA %1$s

            - [ ] TASKWORD %1$s

              TASKPARA %1$s
            """.formatted(FILL);

    static final String LEVELS = """
            - LEVELONE %1$s
              - LEVELTWO %1$s
                - LEVELTHREE %1$s

                  LEVELTHREEPARA %1$s

                LEVELTWOPARA %1$s
            """.formatted(FILL);

    /** An item whose content starts with a code block, beside an item that starts with text. */
    static final String BLOCK_FIRST = """
            - SIBLINGWORD text
            - ```
              BLOCKFIRST = 1
              ```
            """;

    static final String ALL = ORDERED + "\nBetween.\n\n" + UNORDERED + "\nBetween.\n\n" + LEVELS
            + "\nBetween.\n\n" + BLOCK_FIRST;

    static byte[] pdfBytes(String markdown) {
        return MarkdownComposer.builder().theme(THEME).build().render(markdown).toPdfBytes();
    }

    static byte[] docxBytes(String markdown) {
        return MarkdownComposer.builder().theme(THEME).build().render(markdown).toDocxBytes();
    }

    static final ListMarks PDF = ListMarks.read(pdfBytes(ALL));
    static final org.w3c.dom.Document DOCX = ListMarks.docxXml(docxBytes(ALL));

    static double textX(String word) {
        return PDF.find(word).x();
    }

    @Nested
    class Pdf {

        @ParameterizedTest(name = "{0}")
        @CsvSource({"ONEWORD", "NINEWORD", "TENWORD", "NINETYNINE", "HUNDREDWORD", "BULLETWORD", "TASKWORD",
                "LEVELONE", "LEVELTWO", "LEVELTHREE"})
        void wrappedLinesHangUnderTheItemText(String word) {
            assertThat(PDF.nextLineX(word)).as("wrapped line of %s", word)
                    .isCloseTo(textX(word), offset(TOLERANCE));
        }

        @ParameterizedTest(name = "{0} and {1}")
        @CsvSource({"ONEWORD,TENWORD", "NINEWORD,TENWORD", "NINETYNINE,HUNDREDWORD", "BULLETWORD,TASKWORD"})
        void theItemsOfOneListShareOneTextColumn(String one, String other) {
            assertThat(textX(other)).isCloseTo(textX(one), offset(TOLERANCE));
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource({"'10.TENWORD', 2", "'100.HUNDREDWORD', 3"})
        void theWidestMarkerOfAListIsFollowedByTwoBlanks(String drawn, int dot) {
            ListMarks.Glyph period = PDF.find(drawn, dot);
            ListMarks.Glyph text = PDF.find(drawn, dot + 1);
            assertThat(period.text()).isEqualTo(".");
            assertThat(text.x() - period.right()).as("the gap after the widest number")
                    .isCloseTo(2 * period.blank(), offset(0.05));
        }

        @ParameterizedTest(name = "{0} after {1}")
        @CsvSource({"TENPARA,TENWORD", "HUNDREDPARA,HUNDREDWORD", "BULLETPARA,BULLETWORD", "TASKPARA,TASKWORD",
                "LEVELTHREEPARA,LEVELTHREE", "LEVELTWOPARA,LEVELTWO"})
        void aLaterParagraphStartsAtTheItemText(String paragraph, String item) {
            assertThat(textX(paragraph)).isCloseTo(textX(item), offset(TOLERANCE));
        }

        @Test
        void aLaterCodeBlockQuoteAndTableStartAtTheItemText() {
            double text = textX("TENWORD");
            SoftAssertions soft = new SoftAssertions();
            soft.assertThat(PDF.largestFillAround("TENCODE").getMinX()).as("code panel")
                    .isCloseTo(text, offset(TOLERANCE));
            soft.assertThat(PDF.largestFillAround("TENQUOTE").getMinX()).as("quote panel")
                    .isCloseTo(text, offset(TOLERANCE));
            soft.assertThat(PDF.largestFillAround("TENTABLE").getMinX()).as("table")
                    .isCloseTo(text, offset(TOLERANCE));
            soft.assertAll();
        }

        @Test
        void eachLevelStartsItsTextRightOfTheLevelAbove() {
            assertThat(textX("LEVELTWO")).isGreaterThan(textX("LEVELONE") + 1);
            assertThat(textX("LEVELTHREE")).isGreaterThan(textX("LEVELTWO") + 1);
        }

        @Test
        void anItemThatStartsWithABlockPutsTheBlockAtTheTextColumn() {
            Rectangle2D code = PDF.largestFillAround("BLOCKFIRST");
            assertThat(code.getMinX()).isCloseTo(textX("SIBLINGWORD"), offset(TOLERANCE));
        }

        @Test
        void anItemThatStartsWithABlockDrawsItsMarkerAboveTheBlock() {
            // The marker line has no text: only the bullet, between the sibling's line and the block.
            Rectangle2D code = PDF.largestFillAround("BLOCKFIRST");
            ListMarks.Glyph sibling = PDF.find("SIBLINGWORD");
            assertThat(PDF.fills).as("the bullet of the item that starts with a block")
                    .anySatisfy(fill -> {
                        Rectangle2D b = fill.bounds();
                        assertThat(fill.page()).isEqualTo(sibling.page());
                        assertThat(b.getWidth()).isLessThan(8);
                        assertThat(b.getMaxX()).isLessThan(code.getMinX());
                        assertThat(b.getCenterY()).isBetween(code.getMaxY(), sibling.baseline());
                    });
        }

        @Test
        void itemTextThatLooksLikeAMarkerIsKept() {
            String markdown = "- \\- DASHTEXT\n- \\* STARTEXT\n- \\+ PLUSTEXT\n- • DOTTEXT\n";
            ListMarks marks = ListMarks.read(pdfBytes(markdown));
            org.w3c.dom.Document docx = ListMarks.docxXml(docxBytes(markdown));
            for (String text : new String[] {"- DASHTEXT", "* STARTEXT", "+ PLUSTEXT", "• DOTTEXT"}) {
                // Each lookup throws an AssertionError naming the text when it is not there.
                marks.find(text.replace(" ", ""));
                ListMarks.docxParagraph(docx, text);
            }
        }

        @Test
        void anEmptyItemKeepsItsMarkerLine() {
            // An empty item cannot interrupt a paragraph, so it opens the list.
            ListMarks marks = ListMarks.read(pdfBytes("7.\n8. EMPTYNEXT\n\nApart.\n\n7. FULLONE\n8. FULLNEXT\n"));
            ListMarks.Glyph empty = marks.find("7.");
            double emptyStep = empty.baseline() - marks.find("EMPTYNEXT").baseline();
            double fullStep = marks.find("FULLONE").baseline() - marks.find("FULLNEXT").baseline();
            assertThat(emptyStep).as("the empty item takes one line, as a full one does")
                    .isCloseTo(fullStep, offset(TOLERANCE));
        }

        @Test
        void anItemTallerThanAPageKeepsItsTextColumnOnTheNextPage() {
            String md = "Lead.\n\n10. TALLITEM " + (FILL + " ").repeat(60) + "\n\n    TALLPARA " + FILL + "\n";
            ListMarks marks = ListMarks.read(pdfBytes(md));
            ListMarks.Glyph item = marks.find("TALLITEM");
            ListMarks.Line next = marks.lines().stream().filter(l -> l.page() == item.page() + 1)
                    .findFirst().orElseThrow();
            assertThat(next.minX()).as("first line on the next page").isCloseTo(item.x(), offset(TOLERANCE));
            assertThat(marks.find("TALLPARA").x()).as("later paragraph").isCloseTo(item.x(), offset(TOLERANCE));
        }
    }

    @Nested
    class Docx {

        /** Where the item's text starts in the DOCX, from the page margin, in points. */
        double textColumn(String word) {
            return ListMarks.indent(ListMarks.docxParagraph(DOCX, word), "left") / 20.0;
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource({"ONEWORD", "TENWORD", "HUNDREDWORD", "BULLETWORD", "TASKWORD", "LEVELONE", "LEVELTWO",
                "LEVELTHREE"})
        void anItemHangsItsLinesAtItsTextWithATabAfterTheMarker(String word) {
            Element p = ListMarks.docxParagraph(DOCX, word);
            int left = ListMarks.indent(p, "left");
            assertThat(ListMarks.indent(p, "hanging")).as("w:hanging").isPositive();
            if (p.getElementsByTagName("w:numPr").getLength() > 0) {
                // A Word list item: Word writes its marker and the tab after it from the list's level.
                assertThat(ListMarks.tabCharacters(p)).as("no typed tab in a Word list item").isZero();
                return;
            }
            assertThat(ListMarks.tabCharacters(p)).as("a tab after the marker").isEqualTo(1);
            assertThat(ListMarks.tabStop(p)).as("tab stop at the text").isEqualTo(left);
        }

        @ParameterizedTest(name = "{0}")
        @CsvSource({"ONEWORD", "TENWORD", "HUNDREDWORD", "BULLETWORD", "TASKWORD"})
        void theTextColumnIsThePdfTextColumn(String word) {
            double pdfColumn = textX(word) - THEME.tokens().page().margin().left();
            assertThat(textColumn(word)).isCloseTo(pdfColumn, offset(TOLERANCE));
        }

        /**
         * A bulleted level is a Word list with a text bullet (•, ◦, ▪), wider than the PDF's drawn
         * bullet, so its text starts a little right of the PDF's: as measured, 0.5, 2.7 and 4.2 pt
         * at the three levels of this loose list, each level a Word list of its own.
         */
        @ParameterizedTest(name = "{0}")
        @CsvSource({"LEVELONE, 0.53", "LEVELTWO, 2.71", "LEVELTHREE, 4.22"})
        void aBulletedLevelStartsItsTextWhereItsTextBulletLeavesIt(String word, double right) {
            double pdfColumn = textX(word) - THEME.tokens().page().margin().left();
            assertThat(ListMarks.docxParagraph(DOCX, word).getElementsByTagName("w:numPr").getLength())
                    .as("a Word list item").isOne();
            assertThat(textColumn(word) - pdfColumn).isCloseTo(right, offset(0.1));
        }

        @ParameterizedTest(name = "{0} and {1}")
        @CsvSource({"ONEWORD,TENWORD", "NINETYNINE,HUNDREDWORD", "BULLETWORD,TASKWORD",
                "TENWORD,TENPARA", "HUNDREDWORD,HUNDREDPARA", "TASKWORD,TASKPARA", "LEVELTHREE,LEVELTHREEPARA",
                "LEVELTWO,LEVELTWOPARA"})
        void itemsAndTheirLaterParagraphsShareOneTextColumn(String one, String other) {
            assertThat(textColumn(other)).isCloseTo(textColumn(one), offset(0.05));
        }

        @Test
        void anItemThatStartsWithABlockWritesItsMarkerParagraphBeforeTheBlock() {
            // The code block is a table; the item's marker line is the hanging paragraph before it.
            org.w3c.dom.NodeList tables = DOCX.getElementsByTagName("w:tbl");
            Element block = null;
            for (int i = 0; i < tables.getLength(); i++) {
                Element table = (Element) tables.item(i);
                if (table.getTextContent().contains("BLOCKFIRST")) {
                    block = table;
                }
            }
            assertThat(block).as("the code block's table").isNotNull();
            org.w3c.dom.Node before = block.getPreviousSibling();
            while (before != null && !(before instanceof Element)) {
                before = before.getPreviousSibling();
            }
            assertThat(before).as("the element before the block").isInstanceOf(Element.class);
            Element marker = (Element) before;
            assertThat(marker.getTagName()).isEqualTo("w:p");
            assertThat(marker.getTextContent()).as("the marker line has no text").isBlank();
            assertThat(ListMarks.indent(marker, "hanging")).as("w:hanging").isPositive();
            assertThat(ListMarks.indent(marker, "left")).as("w:ind left at the sibling's text column")
                    .isEqualTo(ListMarks.indent(ListMarks.docxParagraph(DOCX, "SIBLINGWORD"), "left"));
        }
    }
}
