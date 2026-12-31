package io.github.demchaav.markdown.docx;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Markdown lists the engine draws as one list are Word lists in DOCX: each item a paragraph with
 * numbering properties, one numbering definition per list, its levels, formats (numbers, text
 * bullets, or none for task boxes) and start in {@code numbering.xml}. The lists the engine
 * cannot draw the same stay paragraphs, each for its reason, which is asserted here: what the
 * engine list would lose.
 */
class NativeDocxListTest {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    @Nested
    class NumberedLists {

        @Test
        void everyItemIsAWordListItemOfOneDecimalList() {
            Docx docx = Docx.of("Intro.\n\n1. One\n2. Two\n3. Three\n");
            List<Para> items = docx.items("One", "Two", "Three");
            assertThat(items).allSatisfy(p -> assertThat(p.numId()).isNotNull());
            assertThat(items).extracting(Para::numId).containsOnly(items.get(0).numId());
            assertThat(items).extracting(Para::ilvl).containsOnly(0);
            Level level = docx.level(items.get(0));
            assertThat(level.format()).isEqualTo("decimal");
            assertThat(level.text()).isEqualTo("%1.");
            assertThat(level.start()).isEqualTo(1);
        }

        @Test
        void aListThatStartsAtSevenStartsAtSeven() {
            Docx docx = Docx.of("7. Seven\n8. Eight\n9. Nine\n");
            assertThat(docx.level(docx.item("Seven")).start()).isEqualTo(7);
        }

        @Test
        void nestedNumberedListsAreDeeperLevelsOfOneList() {
            Docx docx = Docx.of("1. One\n   1. Two\n      1. Three\n2. Back\n");
            List<Para> items = docx.items("One", "Two", "Three", "Back");
            assertThat(items).extracting(Para::ilvl).containsExactly(0, 1, 2, 0);
            assertThat(items).extracting(Para::numId).containsOnly(items.get(0).numId());
            assertThat(docx.level(items.get(1)).text()).isEqualTo("%2.");
            assertThat(docx.level(items.get(2)).text()).isEqualTo("%3.");
        }

        /**
         * A long numbered item that reaches past the bottom of a page is spaced in Word as a long
         * body paragraph of the same document is: the same exact line pitch, within a few twips.
         * (A one-item list split at a page is written with the pitch of a single line, so its
         * wrapped lines touch.)
         */
        @Test
        void aLongItemAtAPageBottomHasTheLinePitchOfALongParagraph() {
            StringBuilder markdown = new StringBuilder();
            for (int i = 1; i <= 33; i++) {
                markdown.append("Filler paragraph ").append(i).append(".\n\n");
            }
            StringBuilder words = new StringBuilder();
            for (int i = 0; i < 300; i++) {
                words.append("long").append(i).append(' ');
            }
            markdown.append("1. First\n2. Item ").append(words).append("\n3. Third\n\nParagraph ").append(words).append('\n');
            Docx docx = Docx.of(markdown.toString());
            Para item = docx.paragraph("Item long0");
            assertThat(line(item)).as("the item's exact line pitch, in twips")
                    .isCloseTo(line(docx.paragraph("Paragraph long0")), org.assertj.core.data.Offset.offset(5));
            assertThat(item.numId()).isNotNull();
        }

        /** Sibling sub-lists that start alike are one level of one Word list, whatever their widths. */
        @Test
        void siblingSubListsOfDifferentWidthsAreOneLevel() {
            Docx docx = Docx.of("1. a\n   1. x1\n   2. x2\n   3. x3\n   4. x4\n   5. x5\n   6. x6\n   7. x7\n"
                    + "   8. x8\n   9. x9\n   10. x10\n2. b\n   1. y1\n   2. y2\n");
            List<Para> items = docx.items("a", "x1", "x10", "b", "y1", "y2");
            assertThat(items).extracting(Para::numId).containsOnly(items.get(0).numId());
            assertThat(items).extracting(Para::ilvl).containsExactly(0, 1, 1, 0, 1, 1);
        }

        /**
         * Word has one start per level, so a sub-list that starts unlike the first one at its
         * depth is a block of its item, a Word list of its own, and the parent stays one Word list.
         */
        @Test
        void aSubListShapedUnlikeTheFirstAtItsDepthIsAWordListOfItsOwn() {
            Docx docx = Docx.of("1. a\n   1. x\n2. b\n   3. y\n   4. z\n");
            List<Para> joined = docx.items("a", "x", "b");
            assertThat(joined).extracting(Para::numId).containsOnly(joined.get(0).numId());
            assertThat(joined).extracting(Para::ilvl).containsExactly(0, 1, 0);
            Para own = docx.item("y");
            assertThat(own.numId()).isNotNull().isNotEqualTo(joined.get(0).numId());
            assertThat(own.ilvl()).isZero();
            assertThat(docx.level(own).start()).isEqualTo(3);
        }

        @Test
        void aListDeeperThanWordsNineLevelsKeepsTheFirstNineAsLevels() {
            StringBuilder markdown = new StringBuilder();
            for (int level = 0; level < 10; level++) {
                markdown.append("   ".repeat(level)).append("1. L").append(level).append('\n');
            }
            Docx docx = Docx.of(markdown.toString());
            List<Para> levels = docx.items("L0", "L1", "L2", "L3", "L4", "L5", "L6", "L7", "L8");
            assertThat(levels).extracting(Para::numId).containsOnly(levels.get(0).numId());
            assertThat(levels).extracting(Para::ilvl).containsExactly(0, 1, 2, 3, 4, 5, 6, 7, 8);
            Para tenth = docx.item("L9");
            assertThat(tenth.numId()).isNotNull().isNotEqualTo(levels.get(0).numId());
        }

        /**
         * A task child is a Word list of its own, in its item's place, its boxes drawn: Word would
         * give a task level of the parent's list the parent's narrow indents.
         */
        @Test
        void aTaskChildOfANumberedListIsAWordListOfItsOwn() {
            Docx docx = Docx.of("1. One\n   - [ ] task\n   - [x] done\n2. Two\n");
            List<Para> parent = docx.items("One", "Two");
            assertThat(parent).extracting(Para::numId).containsOnly(parent.get(0).numId()).doesNotContainNull();
            List<Para> tasks = docx.items("task", "done");
            assertThat(tasks).extracting(Para::numId).containsOnly(tasks.get(0).numId()).doesNotContainNull()
                    .doesNotContain(parent.get(0).numId());
            assertThat(tasks).allSatisfy(p -> assertThat(p.drawing()).isTrue());
            // the box and its gap hang as in a task list of its own, right of the parent's text
            int boxHanging = indent(Docx.of("- [ ] open\n").item("open"), "hanging");
            assertThat(tasks).allSatisfy(p -> assertThat(indent(p, "hanging")).isEqualTo(boxHanging));
            assertThat(indent(tasks.get(0), "left") - boxHanging).isGreaterThanOrEqualTo(indent(parent.get(0), "left"));
        }

        @Test
        void twoAdjacentListsAreTwoWordListsThatEachStartAtOne() {
            Docx docx = Docx.of("1. A\n2. B\n\nBetween.\n\n1. C\n2. D\n");
            Para first = docx.item("A");
            Para second = docx.item("C");
            assertThat(second.numId()).isNotEqualTo(first.numId());
            assertThat(docx.abstractOf(second.numId())).isNotEqualTo(docx.abstractOf(first.numId()));
            assertThat(docx.level(first).start()).isEqualTo(1);
            assertThat(docx.level(second).start()).isEqualTo(1);
        }

        @Test
        void formattingAndLinksAreKept() {
            Docx docx = Docx.of("1. **Bold** start\n2. A [link](https://example.com) here\n");
            Element bold = docx.item("Bold start").element();
            assertThat(runsWith(bold, "b")).anySatisfy(t -> assertThat(t).contains("Bold"));
            Para link = docx.item("A link here");
            assertThat(link.numId()).isNotNull();
            assertThat(link.element().getElementsByTagNameNS(W, "hyperlink").getLength()).isEqualTo(1);
        }

        @Test
        void theBlocksOfAnItemFollowItsTextBeforeTheNextItem() {
            Docx docx = Docx.of("1. Text\n   ```\n   CODELINE\n   ```\n2. | HEAD |\n   |---|\n   | CELL |\n3. Last\n");
            List<String> order = docx.texts();
            assertThat(order).containsSubsequence("Text", "CODELINE", "HEAD", "CELL", "Last");
            assertThat(docx.paragraph("CODELINE").numId()).isNull();
            assertThat(docx.paragraph("HEAD").numId()).isNull();
            assertThat(docx.items("Text", "Last")).extracting(Para::numId).doesNotContainNull();
        }

        @Test
        void aFootnoteCitedInABlockOfAnItemKeepsItsWayBack() {
            String markdown = "1. Text\n   > quoted[^1]\n2. Next\n\n[^1]: The note.\n";
            Docx docx = Docx.of(markdown);
            assertThat(docx.item("Text").numId()).isNotNull();
            assertThat(docx.bookmarks()).contains("fnref_1");
            docx.keepsFootnoteBothWays();
        }

        /**
         * A sub-list followed by more blocks is one of its item's blocks, in its place, so the
         * order is kept and the parent stays a Word list (the engine puts an item's blocks before
         * its sub-items, so such a list is never the item's sub-items).
         */
        @Test
        void anItemWithASubListFollowedByMoreKeepsItsOrderAndStaysAWordList() {
            // tight: no blank line, so the list is not loose (a loose one would stay paragraphs)
            String markdown = "1. Parent\n   - child a\n   - child b\n   ```\n   AFTERCHILD\n   ```\n2. Next\n";
            Docx docx = Docx.of(markdown);
            assertThat(docx.items("Parent", "Next")).extracting(Para::numId).doesNotContainNull();
            assertThat(docx.texts()).containsSubsequence("Parent", "child a", "child b", "AFTERCHILD", "Next");
            String text = pdfText(Docx.pdf(markdown));
            assertThat(text.indexOf("child b")).isLessThan(text.indexOf("AFTERCHILD"));
            assertThat(text.indexOf("AFTERCHILD")).isLessThan(text.indexOf("Next"));
        }

        /** A numbered sub-list followed by more blocks is a Word list of its own, in its place. */
        @Test
        void aNumberedSubListFollowedByMoreIsAWordListOfItsOwnInItsPlace() {
            String markdown = "1. Parent\n   1. child a\n   2. child b\n   > AFTERCHILD\n   1. last child\n2. Next\n";
            Docx docx = Docx.of(markdown);
            List<Para> parent = docx.items("Parent", "last child", "Next");
            assertThat(parent).extracting(Para::numId).containsOnly(parent.get(0).numId());
            assertThat(parent).extracting(Para::ilvl).containsExactly(0, 1, 0);
            List<Para> own = docx.items("child a", "child b");
            assertThat(own).extracting(Para::numId).containsOnly(own.get(0).numId()).doesNotContainNull()
                    .doesNotContain(parent.get(0).numId());
            assertThat(own).extracting(Para::ilvl).containsOnly(0);
            assertThat(docx.texts()).containsSubsequence("Parent", "child a", "child b", "AFTERCHILD",
                    "last child", "Next");
            String text = pdfText(Docx.pdf(markdown)).replaceAll("\\s+", " ");
            assertThat(text).contains("1. child a").contains("2. child b").contains("1. last child")
                    .contains("2. Next");
        }
    }

    @Nested
    class BulletedLists {

        /** One Word list; levels 1, 2 and 3 have the text bullets •, ◦ and ▪, in bullet format. */
        @Test
        void threeLevelsAreThreeLevelsOfOneListWithTheirTextBullets() {
            Docx docx = Docx.of("- One\n  - Two\n    - Three\n- Back\n");
            List<Para> items = docx.items("One", "Two", "Three", "Back");
            assertThat(items).extracting(Para::numId).containsOnly(items.get(0).numId()).doesNotContainNull();
            assertThat(items).extracting(Para::ilvl).containsExactly(0, 1, 2, 0);
            assertThat(items.subList(0, 3)).extracting(docx::level).containsExactly(
                    new Level("bullet", "\u2022", 1), new Level("bullet", "\u25E6", 1), new Level("bullet", "\u25AA", 1));
            assertThat(items).allSatisfy(p -> assertThat(p.drawing()).as("no drawn bullet").isFalse());
        }

        /** The fourth level starts the bullets again: •. */
        @Test
        void theFourthLevelHasTheFirstBulletAgain() {
            Docx docx = Docx.of("- a\n  - b\n    - c\n      - d\n");
            Para fourth = docx.item("d");
            assertThat(fourth.ilvl()).isEqualTo(3);
            assertThat(docx.level(fourth).text()).isEqualTo("\u2022");
        }

        /** Word has one shape per level: a numbered level under bullets, bullets under numbers. */
        @Test
        void bulletedAndNumberedLevelsMixInOneList() {
            Docx docx = Docx.of("1. One\n   - child a\n   - child b\n2. Two\n   - child c\n");
            List<Para> items = docx.items("One", "child a", "child b", "Two", "child c");
            assertThat(items).extracting(Para::numId).containsOnly(items.get(0).numId());
            assertThat(items).extracting(Para::ilvl).containsExactly(0, 1, 1, 0, 1);
            assertThat(docx.level(items.get(0)).format()).isEqualTo("decimal");
            assertThat(docx.level(items.get(1))).isEqualTo(new Level("bullet", "\u25E6", 1));

            Docx other = Docx.of("- One\n  1. child a\n  2. child b\n- Two\n");
            List<Para> others = other.items("One", "child a", "child b", "Two");
            assertThat(others).extracting(Para::numId).containsOnly(others.get(0).numId());
            assertThat(others).extracting(Para::ilvl).containsExactly(0, 1, 1, 0);
            assertThat(other.level(others.get(0))).isEqualTo(new Level("bullet", "\u2022", 1));
            assertThat(other.level(others.get(1))).isEqualTo(new Level("decimal", "%2.", 1));
        }

        /** Sub-lists of one depth shaped unalike: the first joins, the other is a Word list of its own. */
        @Test
        void aSubListShapedUnlikeTheFirstAtItsDepthIsAWordListOfItsOwn() {
            Docx docx = Docx.of("1. a\n   - x\n2. b\n   1. y\n   2. z\n");
            List<Para> joined = docx.items("a", "x", "b");
            assertThat(joined).extracting(Para::numId).containsOnly(joined.get(0).numId());
            assertThat(joined).extracting(Para::ilvl).containsExactly(0, 1, 0);
            List<Para> own = docx.items("y", "z");
            assertThat(own).extracting(Para::numId).containsOnly(own.get(0).numId()).doesNotContainNull()
                    .doesNotContain(joined.get(0).numId());
            assertThat(own).extracting(Para::ilvl).containsOnly(0);
            assertThat(docx.level(own.get(0)).format()).isEqualTo("decimal");
        }

        @Test
        void formattingAndLinksAreKept() {
            Docx docx = Docx.of("- **Bold** start\n- A [link](https://example.com) here\n");
            Element bold = docx.item("Bold start").element();
            assertThat(docx.item("Bold start").numId()).isNotNull();
            assertThat(runsWith(bold, "b")).anySatisfy(t -> assertThat(t).contains("Bold"));
            Para link = docx.item("A link here");
            assertThat(link.numId()).isNotNull();
            assertThat(link.element().getElementsByTagNameNS(W, "hyperlink").getLength()).isEqualTo(1);
        }

        @Test
        void aFootnoteCitedInABlockOfABulletedItemKeepsItsWayBack() {
            Docx docx = Docx.of("- Text\n  > quoted[^1]\n- Next\n\n[^1]: The note.\n");
            assertThat(docx.items("Text", "Next")).extracting(Para::numId).doesNotContainNull();
            docx.keepsFootnoteBothWays();
        }

        /** An engine item has no anchor, so a bulleted list citing a footnote first stays paragraphs. */
        @Test
        void aBulletedItemThatCitesAFootnoteFirstKeepsItsBackAnchor() {
            Docx docx = Docx.of("- Item with a note[^1]\n- Two\n\n[^1]: The note.\n");
            assertThat(docx.items("Item with a note", "Two")).extracting(Para::numId).containsOnlyNulls();
            docx.keepsFootnoteBothWays();
        }

        /** A task list is a Word list whose level shows no number or bullet; its boxes stay drawn. */
        @Test
        void aTaskListIsAWordListWithItsDrawnBoxes() {
            Docx docx = Docx.of("- [ ] open\n- [x] done\n");
            List<Para> tasks = docx.items("open", "done");
            assertThat(tasks).extracting(Para::numId).containsOnly(tasks.get(0).numId()).doesNotContainNull();
            assertThat(docx.level(tasks.get(0)).format()).isEqualTo("none");
            assertThat(tasks).allSatisfy(p -> assertThat(p.drawing()).as("a drawn box").isTrue());
        }

        /**
         * A long bulleted item that reaches past the bottom of a page has the line pitch of a long
         * body paragraph, as a numbered one has.
         */
        @Test
        void aLongItemAtAPageBottomHasTheLinePitchOfALongParagraph() {
            StringBuilder markdown = new StringBuilder();
            for (int i = 1; i <= 33; i++) {
                markdown.append("Filler paragraph ").append(i).append(".\n\n");
            }
            StringBuilder words = new StringBuilder();
            for (int i = 0; i < 300; i++) {
                words.append("long").append(i).append(' ');
            }
            markdown.append("- First\n- Item ").append(words).append("\n- Third\n\nParagraph ").append(words).append('\n');
            Docx docx = Docx.of(markdown.toString());
            Para item = docx.paragraph("Item long0");
            assertThat(line(item)).as("the item's exact line pitch, in twips")
                    .isCloseTo(line(docx.paragraph("Paragraph long0")), org.assertj.core.data.Offset.offset(5));
            assertThat(item.numId()).isNotNull();
        }

        /**
         * The text bullets are written to the DOCX layout without a skipped layout and without a
         * replacement '?', and strict mode writes the file, in the default and embedded-fonts themes.
         */
        @Test
        void theTextBulletsAreWrittenAsTheyAre() {
            String markdown = "- One\n  - Two\n    - Three\n";
            for (MarkdownTheme theme : List.of(DefaultMarkdownTheme.light(), EmbeddedFontsTheme.light())) {
                MarkdownComposer.Rendered rendered = MarkdownComposer.builder().theme(theme).build().render(markdown);
                Docx docx = Docx.read(rendered.toDocxBytes());
                assertThat(rendered.diagnostics()).as("diagnostics").isEmpty();
                assertThat(docx.items("One", "Two", "Three")).extracting(docx::level).extracting(Level::text)
                        .containsExactly("\u2022", "\u25E6", "\u25AA");
                assertThat(docx.texts()).noneMatch(t -> t.contains("?"));
                assertThatCode(() -> MarkdownComposer.builder().theme(theme).strictMode(true).build()
                        .render(markdown).toDocxBytes()).doesNotThrowAnyException();
            }
        }
    }

    @Nested
    class LooseLists {

        /**
         * A loose item's blocks follow its text, in order, before the next item; the items are
         * Word list items, the blocks are not.
         */
        @Test
        void aLooseNumberedItemKeepsEveryBlockInOrder() {
            Docx docx = Docx.of("1. First.\n\n   SECONDPARA\n\n   ```\n   CODELINE\n   ```\n\n   > QUOTED\n\n"
                    + "   | HEAD |\n   |---|\n   | CELL |\n\n2. Next\n");
            assertThat(docx.items("First.", "Next")).extracting(Para::numId).doesNotContainNull()
                    .containsOnly(docx.item("First.").numId());
            assertThat(docx.texts()).containsSubsequence("First.", "SECONDPARA", "CODELINE", "QUOTED", "HEAD", "CELL",
                    "Next");
            for (String block : List.of("SECONDPARA", "CODELINE", "QUOTED", "HEAD")) {
                assertThat(docx.paragraph(block).numId()).as(block).isNull();
            }
        }

        @Test
        void aLooseBulletedItemKeepsEveryBlockInOrder() {
            Docx docx = Docx.of("- First.\n\n  SECONDPARA\n\n  > QUOTED\n\n- Next\n");
            assertThat(docx.items("First.", "Next")).extracting(Para::numId).doesNotContainNull();
            assertThat(docx.level(docx.item("First."))).isEqualTo(new Level("bullet", "\u2022", 1));
            assertThat(docx.texts()).containsSubsequence("First.", "SECONDPARA", "QUOTED", "Next");
            assertThat(docx.paragraph("SECONDPARA").numId()).isNull();
        }

        /** A loose list's sub-list is one of its item's blocks, a Word list of its own, in its place. */
        @Test
        void aLooseItemsSubListIsAWordListOfItsOwnInItsPlace() {
            Docx docx = Docx.of("1. One\n\n   - sub a\n   - sub b\n\n2. Two\n");
            List<Para> parent = docx.items("One", "Two");
            assertThat(parent).extracting(Para::numId).containsOnly(parent.get(0).numId()).doesNotContainNull();
            List<Para> sub = docx.items("sub a", "sub b");
            assertThat(sub).extracting(Para::numId).containsOnly(sub.get(0).numId()).doesNotContainNull()
                    .doesNotContain(parent.get(0).numId());
            assertThat(docx.texts()).containsSubsequence("One", "sub a", "sub b", "Two");
            // its bullet is the one of its depth in the document, not of the first level of a list
            assertThat(docx.level(sub.get(0))).isEqualTo(new Level("bullet", "\u25E6", 1));
        }
    }

    @Nested
    class ListsThatStayParagraphs {

        /** Task and plain items in one bulleted list: the engine gives them two text columns. */
        @Test
        void aBulletedListMixingTasksAndPlainItemsStaysParagraphs() {
            Docx docx = Docx.of("- [ ] open\n- plain\n- [x] done\n");
            assertThat(docx.items("open", "plain", "done")).extracting(Para::numId).containsOnlyNulls();
            assertThat(docx.items("open", "plain", "done")).allSatisfy(p -> assertThat(p.drawing()).isTrue());
        }

        /** An engine item has no anchor, so a footnote first cited in it would lose its way back. */
        @Test
        void anItemThatCitesAFootnoteFirstKeepsItsBackAnchor() {
            String markdown = "1. Item with a note[^1]\n2. Two\n\n[^1]: The note.\n";
            Docx docx = Docx.of(markdown);
            assertThat(docx.items("Item with a note", "Two")).extracting(Para::numId).containsOnlyNulls();
            assertThat(docx.bookmarks()).contains("fnref_1");
            docx.keepsFootnoteBothWays();
        }

        /** The footnote rule is per list: the parent stays a Word list, the citing child does not. */
        @Test
        void aChildListThatCitesAFootnoteLeavesItsParentAWordList() {
            String markdown = "1. One\n   1. child[^1]\n   2. child b\n2. Two\n\n[^1]: Note.\n";
            Docx docx = Docx.of(markdown);
            assertThat(docx.items("One", "Two")).extracting(Para::numId).doesNotContainNull();
            assertThat(docx.items("child", "child b")).extracting(Para::numId).containsOnlyNulls();
            docx.keepsFootnoteBothWays();
        }

        /** A list's child that can be an engine list is one inside a parent that cannot. */
        @Test
        void aNumberedChildOfAParagraphListIsAWordList() {
            Docx docx = Docx.of("- [ ] One\n- Two\n  1. child a\n  2. child b\n");
            assertThat(docx.items("One", "Two")).extracting(Para::numId).containsOnlyNulls();
            assertThat(docx.items("child a", "child b")).extracting(Para::numId).doesNotContainNull();
        }

        /** Tasks in a numbered list: the engine numbers only the other items, so numbers would change. */
        @Test
        void aNumberedListWithTasksKeepsItsNumbers() {
            String markdown = "1. [ ] task one\n2. plain two\n3. [x] task three\n4. plain four\n";
            Docx docx = Docx.of(markdown);
            assertThat(docx.items("task one", "plain two")).extracting(Para::numId).containsOnlyNulls();
            String text = pdfText(Docx.pdf(markdown)).replaceAll("\\s+", " ");
            assertThat(text).contains("2. plain two").contains("4. plain four");
        }
    }

    // ------------------------------------------------------------------ reading

    static List<String> runsWith(Element paragraph, String property) {
        List<String> texts = new ArrayList<>();
        NodeList runs = paragraph.getElementsByTagNameNS(W, "r");
        for (int i = 0; i < runs.getLength(); i++) {
            Element run = (Element) runs.item(i);
            NodeList props = run.getElementsByTagNameNS(W, "rPr");
            if (props.getLength() > 0 && ((Element) props.item(0)).getElementsByTagNameNS(W, property).getLength() > 0) {
                texts.add(run.getTextContent());
            }
        }
        return texts;
    }

    static String pdfText(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A body paragraph: its text and, for a Word list item, its list and level. */
    record Para(Element element, String text, String numId, Integer ilvl, boolean drawing) {
    }

    /** A paragraph's exact line pitch in twips (its {@code w:spacing} {@code w:line}). */
    static int line(Para paragraph) {
        NodeList spacing = paragraph.element().getElementsByTagNameNS(W, "spacing");
        assertThat(spacing.getLength()).as("spacing of " + paragraph.text()).isPositive();
        Element first = (Element) spacing.item(0);
        assertThat(first.getAttributeNS(W, "lineRule")).as("line rule of " + paragraph.text()).isEqualTo("exact");
        return Integer.parseInt(first.getAttributeNS(W, "line"));
    }

    /** A paragraph's {@code w:ind} attribute in twips, 0 when it has none. */
    static int indent(Para paragraph, String attribute) {
        NodeList ind = paragraph.element().getElementsByTagNameNS(W, "ind");
        if (ind.getLength() == 0) {
            return 0;
        }
        String value = ((Element) ind.item(0)).getAttributeNS(W, attribute);
        return value.isEmpty() ? 0 : Integer.parseInt(value);
    }

    /** One level of a numbering definition. */
    record Level(String format, String text, int start) {
    }

    /** The paragraphs of a DOCX body and its numbering definitions. */
    static final class Docx {

        final List<Para> paragraphs = new ArrayList<>();
        final Map<String, String> abstractOfNum = new HashMap<>();
        final Map<String, Element> abstracts = new HashMap<>();
        final Document document;

        private Docx(Map<String, byte[]> parts) {
            document = parse(parts.get("word/document.xml"));
            NodeList all = document.getElementsByTagNameNS(W, "p");
            for (int i = 0; i < all.getLength(); i++) {
                Element p = (Element) all.item(i);
                Element numPr = first(p, "numPr");
                String numId = numPr == null ? null : val(first(numPr, "numId"));
                Integer ilvl = numPr == null ? null : Integer.valueOf(val(first(numPr, "ilvl")));
                paragraphs.add(new Para(p, text(p), numId, ilvl, p.getElementsByTagNameNS(W, "drawing").getLength() > 0));
            }
            byte[] numbering = parts.get("word/numbering.xml");
            if (numbering != null) {
                Document n = parse(numbering);
                NodeList nums = n.getElementsByTagNameNS(W, "num");
                for (int i = 0; i < nums.getLength(); i++) {
                    Element num = (Element) nums.item(i);
                    abstractOfNum.put(num.getAttributeNS(W, "numId"), val(first(num, "abstractNumId")));
                }
                NodeList abstractNums = n.getElementsByTagNameNS(W, "abstractNum");
                for (int i = 0; i < abstractNums.getLength(); i++) {
                    Element a = (Element) abstractNums.item(i);
                    abstracts.put(a.getAttributeNS(W, "abstractNumId"), a);
                }
            }
        }

        static Docx of(String markdown) {
            return read(docx(markdown));
        }

        static Docx read(byte[] docx) {
            Map<String, byte[]> parts = new HashMap<>();
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
                for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                    parts.put(e.getName(), zip.readAllBytes());
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new Docx(parts);
        }

        static byte[] docx(String markdown) {
            return composer().render(markdown).toDocxBytes();
        }

        static byte[] pdf(String markdown) {
            return composer().render(markdown).toPdfBytes();
        }

        static MarkdownComposer composer() {
            return MarkdownComposer.builder().theme(DefaultMarkdownTheme.light()).build();
        }

        /** The first paragraph that holds {@code text}, as a list item or not. */
        Para paragraph(String text) {
            return paragraphs.stream().filter(p -> p.text().contains(text)).findFirst()
                    .orElseThrow(() -> new AssertionError("no paragraph holds " + text + ": " + texts()));
        }

        /** The paragraph whose text is {@code text}. */
        Para item(String text) {
            return paragraphs.stream().filter(p -> clean(p.text()).equals(text))
                    .findFirst().orElseThrow(() -> new AssertionError("no item " + text + ": " + texts()));
        }

        /**
         * A paragraph's text without what the other route types before it (its number) and the
         * footnote references in it.
         */
        static String clean(String text) {
            return text.strip().replaceFirst("^\\d+\\.", "").replaceAll("\\[\\d+]", "").strip();
        }

        List<Para> items(String... texts) {
            List<Para> items = new ArrayList<>();
            for (String text : texts) {
                items.add(item(text));
            }
            return items;
        }

        List<String> texts() {
            return paragraphs.stream().map(p -> clean(p.text())).filter(t -> !t.isBlank()).toList();
        }

        String abstractOf(String numId) {
            return abstractOfNum.get(numId);
        }

        Level level(Para item) {
            Element definition = abstracts.get(abstractOf(item.numId()));
            NodeList levels = definition.getElementsByTagNameNS(W, "lvl");
            for (int i = 0; i < levels.getLength(); i++) {
                Element level = (Element) levels.item(i);
                if (Integer.parseInt(level.getAttributeNS(W, "ilvl")) == item.ilvl()) {
                    return new Level(val(first(level, "numFmt")), val(first(level, "lvlText")),
                            Integer.parseInt(val(first(level, "start"))));
                }
            }
            throw new AssertionError("no level " + item.ilvl());
        }

        Set<String> bookmarks() {
            Set<String> names = new HashSet<>();
            NodeList all = document.getElementsByTagNameNS(W, "bookmarkStart");
            for (int i = 0; i < all.getLength(); i++) {
                names.add(((Element) all.item(i)).getAttributeNS(W, "name"));
            }
            return names;
        }

        /** The bookmarks the document's internal hyperlinks jump to. */
        List<String> anchors() {
            List<String> anchors = new ArrayList<>();
            NodeList all = document.getElementsByTagNameNS(W, "hyperlink");
            for (int i = 0; i < all.getLength(); i++) {
                String anchor = ((Element) all.item(i)).getAttributeNS(W, "anchor");
                if (!anchor.isEmpty()) {
                    anchors.add(anchor);
                }
            }
            return anchors;
        }

        /** A footnote kept both ways: its citation's bookmark, a jump to the note and one back. */
        void keepsFootnoteBothWays() {
            assertThat(bookmarks()).as("the citation's bookmark").contains("fnref_1");
            List<String> anchors = anchors();
            assertThat(anchors).as("the jump back to the citation").contains("fnref_1");
            assertThat(anchors).as("the jump to the note").anyMatch(a -> !a.equals("fnref_1") && bookmarks().contains(a));
        }

        private static String text(Element paragraph) {
            StringBuilder text = new StringBuilder();
            NodeList all = paragraph.getElementsByTagNameNS(W, "t");
            for (int i = 0; i < all.getLength(); i++) {
                text.append(all.item(i).getTextContent());
            }
            return text.toString();
        }

        private static Element first(Element parent, String name) {
            if (parent == null) {
                return null;
            }
            NodeList all = parent.getElementsByTagNameNS(W, name);
            return all.getLength() == 0 ? null : (Element) all.item(0);
        }

        private static String val(Element element) {
            return element == null ? null : element.getAttributeNS(W, "val");
        }

        private static Document parse(byte[] xml) {
            try {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
