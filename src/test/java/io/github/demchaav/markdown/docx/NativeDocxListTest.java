package io.github.demchaav.markdown.docx;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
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

/**
 * Markdown lists the engine draws as one list are Word lists in DOCX: each item a paragraph with
 * numbering properties, one numbering definition per list, its levels, formats and start in
 * {@code numbering.xml}. The lists the engine cannot draw the same stay paragraphs, each for its
 * reason, which is asserted here: what the engine list would lose.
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

        @Test
        void aTaskChildOfANumberedListLeavesItsParentAWordList() {
            Docx docx = Docx.of("1. One\n   - [ ] task\n   - [x] done\n2. Two\n");
            assertThat(docx.items("One", "Two")).extracting(Para::numId).doesNotContainNull();
            assertThat(docx.items("task", "done")).extracting(Para::numId).containsOnlyNulls();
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
    class ListsThatStayParagraphs {

        @Test
        void aBulletedListStaysParagraphsWithItsDrawnBullets() {
            Docx docx = Docx.of("- one\n- two\n");
            assertThat(docx.items("one", "two")).extracting(Para::numId).containsOnlyNulls();
        }

        @Test
        void aTaskListStaysParagraphsWithItsDrawnBoxes() {
            Docx docx = Docx.of("- [ ] open\n- [x] done\n");
            assertThat(docx.items("open", "done")).extracting(Para::numId).containsOnlyNulls();
            assertThat(docx.items("open", "done")).allSatisfy(p -> assertThat(p.drawing()).isTrue());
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
            Docx docx = Docx.of("- One\n  1. child a\n  2. child b\n- Two\n");
            assertThat(docx.items("One", "Two")).extracting(Para::numId).containsOnlyNulls();
            assertThat(docx.items("child a", "child b")).extracting(Para::numId).doesNotContainNull();
        }

        /** A loose list with blocks: the engine has one spacing for between items and inside an item. */
        @Test
        void aLooseListWithBlocksStaysParagraphs() {
            Docx docx = Docx.of("1. First.\n\n   Second paragraph.\n\n2. Next\n");
            assertThat(docx.items("First.", "Next")).extracting(Para::numId).containsOnlyNulls();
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
