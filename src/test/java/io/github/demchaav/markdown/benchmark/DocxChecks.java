package io.github.demchaav.markdown.benchmark;

import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Observer;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Reads;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

import static io.github.demchaav.markdown.benchmark.BenchmarkRenders.WHOLE;

/**
 * The DOCX checks. They read OOXML only, so they do not show how Word draws a page or where it
 * breaks pages. Twips are twentieths of a point.
 */
final class DocxChecks {

    private static final List<String> TABLE_8_HEADER =
            List.of("ID", "Component", "Module", "Status", "Description");
    private static final List<String> NESTED_TABLE_HEADER = List.of("Parameter", "Value");
    /**
     * The list items of the benchmark that are not Word list items yet, in document order: every
     * bulleted item, and the items of section 9's loose numbered list with more than a paragraph.
     */
    private static final List<String> NOT_WORD_LIST_ITEMS_YET = List.of("Currency:", "Mathematics:", "Symbols:",
            "Punctuation:", "HTML entities:", "Escaped Markdown:", "PDF export", "Embedded fonts",
            "Presentation generation", "Image rendering", "Important:", "Optional:", "Execute ",
            "Read the documentation.", "Document preparation", "Initialize the rendering engine.",
            "Register the required fonts.", "Process document elements.");
    private static final int[] EVERYTHING = {WHOLE, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10};

    private final BenchmarkRenders renders;
    private final List<BenchmarkCheck> checks = new ArrayList<>();

    private DocxChecks(BenchmarkRenders renders) {
        this.renders = renders;
    }

    static List<BenchmarkCheck> run(BenchmarkRenders renders) {
        DocxChecks checks = new DocxChecks(renders);
        checks.document();
        checks.textAndLinks();
        checks.lists();
        checks.quotesAndCode();
        checks.tables();
        checks.images();
        checks.extensions();
        return checks.checks;
    }

    private BenchmarkCheck check(String id, Reads reads, String requirement) {
        BenchmarkCheck check = new BenchmarkCheck(id, reads, requirement);
        checks.add(check);
        return check;
    }

    private void on(String id, String requirement, Observer<DocxXml> observer, int... numbers) {
        check(id, Reads.STRUCTURE, requirement).on(renders.docx(numbers), observer);
    }

    // ---- the document as a whole ----

    private void document() {
        check("docx.renders", Reads.RENDER, "every part and the whole document render")
                .rendered(renders.docx(EVERYTHING));
        BenchmarkCheck text = check("docx.text", Reads.STRUCTURE, "all expected text is in the document in order");
        BenchmarkCheck headings = check("docx.headings", Reads.STRUCTURE,
                "every heading, and nothing else, has a heading style");
        BenchmarkCheck levels = check("docx.heading-levels", Reads.STRUCTURE,
                "heading styles and outline levels match the Markdown levels");
        for (int number : EVERYTHING) {
            List<String> expected = BenchmarkSource.expectedText(number);
            List<BenchmarkSource.Heading> source = BenchmarkSource.headings(renders.source(number));
            text.on(renders.docx(number), docx -> missing(expected, docx.bodyText()));
            headings.on(renders.docx(number), docx -> {
                List<String> actual = headings(docx).stream().map(DocxXml::text).toList();
                List<String> wanted = source.stream().map(BenchmarkSource.Heading::text).toList();
                return actual.equals(wanted) ? null : "expected the headings " + wanted + " but they are " + actual;
            });
            levels.on(renders.docx(number), docx -> levels(docx, source));
        }
        // A part with a table in a list is checked apart from the others. Otherwise the same
        // failure in another part would look like the one that is known for these two.
        Observer<DocxXml> keepNext = docx -> unmarked(headings(docx), "keepNext", "heading");
        Observer<DocxXml> cantSplit = docx -> unmarked(DocxXml.all(docx.body(), "tr"), "cantSplit", "table row");
        on("docx.heading-keep-next", "every heading is kept with the next paragraph", keepNext,
                0, 1, 2, 3, 4, 5, 6, 7, 8, 10);
        on("docx.heading-keep-next-table-in-list",
                "every heading of a document with a table in a list is kept with the next paragraph",
                keepNext, WHOLE, 9);
        on("docx.row-cant-split", "every table row is kept on one page", cantSplit, 3, 4, 5, 7, 8, 10);
        on("docx.row-cant-split-table-in-list",
                "every table row of a document with a table in a list is kept on one page", cantSplit, WHOLE, 9);
    }

    private static List<Element> headings(DocxXml docx) {
        return docx.paragraphs().stream().filter(p -> docx.headingStyle(p) > 0).toList();
    }

    private static String missing(List<String> expected, String actual) {
        List<String> missing = BenchmarkSource.missing(expected, actual);
        return missing.isEmpty() ? null : "missing or out of order: " + String.join(" | ", missing);
    }

    private static String levels(DocxXml docx, List<BenchmarkSource.Heading> source) {
        List<Element> headings = headings(docx);
        if (headings.size() != source.size()) {
            return "expected " + source.size() + " headings but found " + headings.size();
        }
        List<String> wrong = new ArrayList<>();
        boolean allOneDeeper = true;
        for (int i = 0; i < source.size(); i++) {
            int level = source.get(i).level();
            int style = docx.headingStyle(headings.get(i));
            int outline = docx.outlineLevel(headings.get(i));
            allOneDeeper &= style == level + 1 && outline == level + 1;
            if (style != level || outline != level) {
                wrong.add("level " + level + " has style " + style + " and outline level " + outline);
            }
        }
        if (wrong.isEmpty()) {
            return null;
        }
        return allOneDeeper ? "every heading style and outline level is one deeper than in Markdown"
                : String.join(" | ", wrong);
    }

    /** Looks at the properties of each element only, not at those of elements inside it. */
    private static String unmarked(List<Element> elements, String property, String name) {
        if (elements.isEmpty()) {
            return "there is no " + name;
        }
        List<String> missing = elements.stream()
                .filter(e -> DocxXml.children(e, e.getLocalName() + "Pr").stream()
                        .noneMatch(properties -> DocxXml.isOn(properties, property)))
                .map(DocxXml::text).toList();
        if (missing.isEmpty()) {
            return null;
        }
        return missing.size() == elements.size() ? "no " + name + " has " + property
                : "without " + property + ": " + String.join(" | ", missing);
    }

    // ---- text and links ----

    private void textAndLinks() {
        on("docx.languages-and-symbols", "text in other scripts and special symbols is kept", docx -> {
            String text = BenchmarkSource.compact(docx.bodyText());
            for (String wanted : List.of(PdfChecks.CYRILLIC, PdfChecks.JAPANESE, PdfChecks.ARABIC, "₴500",
                    "©®™±" + PdfChecks.SIGNS)) {
                if (!text.contains(BenchmarkSource.compact(wanted))) {
                    return "not in the document: " + wanted;
                }
            }
            return null;
        }, WHOLE, 1);
        on("docx.emoji", "each emoji is in the document as a character or picture", docx -> {
            Element line = docx.paragraph("Emoji:");
            if (line == null) {
                return "the text around it is missing";
            }
            long pictures = DocxXml.all(line, "drawing").size();
            long characters = PdfChecks.EMOJI.stream().filter(DocxXml.text(line)::contains).count();
            return pictures + characters >= PdfChecks.EMOJI.size() ? null : "an emoji is missing";
        }, WHOLE, 1);
        on("docx.emoji-in-table", "each emoji in the table is there as a character or picture", docx -> {
            Element table = docx.table(List.of("Feature", "Description", "Status"));
            if (table == null) {
                return "the table is missing";
            }
            for (int row = 1; row <= 2; row++) {
                Element status = DocxXml.children(DocxXml.children(table, "tr").get(row), "tc").get(2);
                if (!DocxXml.text(status).contains("✅") && DocxXml.all(status, "drawing").isEmpty()) {
                    return "an emoji is missing";
                }
            }
            return null;
        }, WHOLE, 5);
        Predicate<Element> bold = r -> DocxXml.isOn(r, "b");
        Predicate<Element> italic = r -> DocxXml.isOn(r, "i");
        on("docx.bold-and-italic", "bold, italic and bold italic text keep their formatting", docx -> {
            Element p = docx.paragraph("This paragraph contains");
            return p != null && runs(p, "bold text", bold.and(italic.negate()))
                    && runs(p, "italic text", italic.and(bold.negate()))
                    && runs(p, "bold and italic text", bold.and(italic)) ? null : "bold or italic is missing";
        }, WHOLE, 1);
        on("docx.strikethrough", "strikethrough text keeps its formatting", docx -> {
            Element p = docx.paragraph("This paragraph contains");
            return p != null && runs(p, "strikethrough text", r -> DocxXml.isOn(r, "strike"))
                    ? null : "strikethrough is missing";
        }, WHOLE, 1);
        on("docx.inline-code", "inline code has a background", docx -> {
            Element p = docx.paragraph("This paragraph contains");
            return p != null && runs(p, "inline code", DocxChecks::isShaded)
                    ? null : "the inline code has no background";
        }, WHOLE, 1);
        on("docx.hard-line-breaks-in-metadata", "each metadata field starts a new line",
                docx -> breaks(docx, "Document version: 1.0.0", "Author: Engineering Team",
                        "Purpose: PDF and DOCX rendering comparison"), WHOLE, 0);
        on("docx.hard-line-breaks-in-paragraph", "each hard line break starts a new line",
                docx -> breaks(docx, "First line.", "Second line.", "Third line."), WHOLE, 3);
        BenchmarkCheck links = check("docx.links", Reads.STRUCTURE, "every link has the right text and address");
        List<String> all = PdfChecks.allLinks();
        links.on(renders.docx(2), docx -> links(docx, all.subList(0, 1)));
        links.on(renders.docx(5), docx -> links(docx, all.subList(1, 2)));
        links.on(renders.docx(6), docx -> links(docx, all.subList(2, all.size())));
        links.on(renders.docx(WHOLE), docx -> links(docx, all));
    }

    private static boolean isShaded(Element run) {
        String fill = DocxXml.attribute(DocxXml.first(run, "shd"), "fill");
        return fill != null && !fill.equalsIgnoreCase("auto") && !fill.equalsIgnoreCase("FFFFFF");
    }

    /** Whether {@code text} is in the paragraph and every run that holds part of it passes {@code test}. */
    private static boolean runs(Element paragraph, String text, Predicate<Element> test) {
        int from = DocxXml.text(paragraph).indexOf(text);
        return from >= 0 && runs(paragraph, from, from + text.length(), test);
    }

    private static boolean runs(Element paragraph, int from, int to, Predicate<Element> test) {
        int at = 0;
        boolean found = false;
        for (Element run : DocxXml.all(paragraph, "r")) {
            int end = at + DocxXml.text(run).length();
            if (end > from && at < to) {
                found = true;
                if (!test.test(run)) {
                    return false;
                }
            }
            at = end;
        }
        return found;
    }

    private static String breaks(DocxXml docx, String... lines) {
        Element paragraph = docx.paragraph(lines[0]);
        if (paragraph == null) {
            return "the paragraph is missing";
        }
        List<String> actual = DocxXml.text(paragraph).lines().map(String::strip).toList();
        return actual.equals(Arrays.asList(lines)) ? null : "the lines are " + actual;
    }

    private static String links(DocxXml docx, List<String> expected) {
        List<String> actual = new ArrayList<>();
        String target = null;
        StringBuilder text = new StringBuilder();
        for (Element link : DocxXml.all(docx.body(), "hyperlink")) {
            String next = docx.linkTarget(link);
            if (next == null) {
                continue;
            }
            if (target != null && !target.equals(next)) {
                actual.add(text + " -> " + target);
                text.setLength(0);
            }
            target = next;
            text.append(BenchmarkSource.compact(DocxXml.text(link)));
        }
        if (target != null) {
            actual.add(text + " -> " + target);
        }
        return actual.equals(expected) ? null : "expected the links " + expected + " but they are " + actual;
    }

    // ---- lists ----

    private void lists() {
        on("docx.list-numbers", "each item has its number, as text or as a Word list number", docx -> {
            Map<Element, String> wordNumbers = wordNumbers(docx);
            for (String item : PdfChecks.NUMBERED) {
                String wanted = item.substring(item.indexOf(' ') + 1);
                Element p = item(docx, wanted);
                String number = p == null ? null : wordNumbers.get(p);
                String shown = p == null ? "" : number != null ? number + " " + DocxXml.text(p)
                        : DocxXml.text(markerAndText(p));
                if (!BenchmarkSource.compact(shown).startsWith(BenchmarkSource.compact(item))) {
                    return "the number is missing or wrong: " + item;
                }
            }
            return null;
        }, WHOLE, 2);
        on("docx.list-nesting", "each list level is indented more, or has a deeper Word list level", docx -> {
            Element middle = item(docx, "PDF export");
            Element inner = item(docx, "Embedded fonts");
            Element outer = item(docx, "Presentation generation");
            if (middle == null || inner == null || outer == null) {
                return "an item is missing";
            }
            return level(docx, outer) < level(docx, middle) && level(docx, middle) < level(docx, inner)
                    ? null : "nested items are not indented";
        }, WHOLE, 2);
        on("docx.task-boxes", "done tasks have a different box from open tasks", docx -> {
            List<String> boxes = new ArrayList<>();
            for (String task : PdfChecks.TASKS) {
                Element p = item(docx, task);
                if (p == null) {
                    return "a task is missing: " + task;
                }
                boxes.add(box(docx, markerAndText(p), task));
            }
            return boxes.get(0).equals(boxes.get(1)) && boxes.get(2).equals(boxes.get(3))
                    && !boxes.get(0).equals(boxes.get(2)) ? null : "done and open tasks do not differ as expected";
        }, WHOLE, 2);
        BenchmarkCheck nativeLists = check("docx.native-lists", Reads.STRUCTURE,
                "bulleted and numbered items are Word list items; task items are not checked");
        List<String> first = List.of("Currency:", "Mathematics:", "Symbols:", "Punctuation:", "HTML entities:",
                "Escaped Markdown:");
        List<String> second = List.of("PDF export", "Embedded fonts", "Presentation generation", "Image rendering",
                "Parse the source document.", "Resolve styles.", "Export the final file.", "Seventh item",
                "Important:", "Optional:", "Execute ", "Read the documentation.");
        List<String> ninth = List.of("Document preparation", "Initialize the rendering engine.",
                "Register the required fonts.", "Process document elements.");
        List<String> all = new ArrayList<>(first);
        all.addAll(second);
        all.addAll(ninth);
        nativeLists.on(renders.docx(1), docx -> nativeLists(docx, first));
        nativeLists.on(renders.docx(2), docx -> nativeLists(docx, second));
        nativeLists.on(renders.docx(9), docx -> nativeLists(docx, ninth));
        nativeLists.on(renders.docx(WHOLE), docx -> nativeLists(docx, all));
        check("docx.list-item-spacing", Reads.STRUCTURE,
                "tight bulleted and numbered lists have the same item spacing (pinned fonts)")
                .on(renders.docxWithPinnedFonts(WHOLE, 2), docx -> PdfChecks.itemSpacing(
                        step(item(docx, "Presentation generation"), item(docx, "Image rendering")),
                        step(item(docx, "Render the document."), item(docx, "Export the final file."))));
    }

    /** The first paragraph of a list item that contains {@code text}, or {@code null}. */
    private static Element item(DocxXml docx, String text) {
        return docx.paragraphs().stream()
                .filter(p -> (DocxXml.depth(p, "tbl") == 0 || layoutTable(p) != null) && docx.headingStyle(p) == 0)
                .filter(p -> DocxXml.text(p).contains(text)).findFirst().orElse(null);
    }

    /**
     * The table around a paragraph if its single row only places two cells side by side, such as a
     * marker and its text. Otherwise {@code null}: a panel has one cell, a Markdown table more rows.
     */
    private static Element layoutTable(Element paragraph) {
        Element cell = (Element) paragraph.getParentNode();
        if (!cell.getLocalName().equals("tc")) {
            return null;
        }
        Element table = (Element) cell.getParentNode().getParentNode();
        List<Element> rows = DocxXml.children(table, "tr");
        return rows.size() == 1 && DocxXml.children(rows.get(0), "tc").size() == 2 ? table : null;
    }

    /** The layout table of an item, or its paragraph if the marker is part of it. */
    private static Element markerAndText(Element paragraph) {
        Element table = layoutTable(paragraph);
        return table == null ? paragraph : table;
    }

    private static boolean isListItem(DocxXml docx, Element paragraph) {
        return DocxXml.first(DocxXml.first(paragraph, "pPr"), "numPr") != null
                || DocxXml.first(docx.style(paragraph), "numPr") != null;
    }

    private static int level(DocxXml docx, Element paragraph) {
        return isListItem(docx, paragraph) ? DocxXml.number(paragraph, "ilvl", "val") : left(paragraph);
    }

    /** The left indent of a paragraph. In a layout table it includes the cells before it. */
    private static int left(Element paragraph) {
        int left = DocxXml.number(DocxXml.first(paragraph, "pPr"), "ind", "left");
        Element table = layoutTable(paragraph);
        if (table != null) {
            Element cell = (Element) paragraph.getParentNode();
            left += start(table) + DocxXml.number(DocxXml.first(cell, "tcMar"), "left", "w");
            for (Element other : DocxXml.children((Element) cell.getParentNode(), "tc")) {
                if (other == cell) {
                    break;
                }
                left += DocxXml.number(DocxXml.first(other, "tcPr"), "tcW", "w");
            }
        }
        return left;
    }

    /** Where the marker of an item starts. */
    private static int markerStart(Element paragraph) {
        Element table = layoutTable(paragraph);
        return table != null ? left(DocxXml.first(table, "p")) : left(paragraph)
                - DocxXml.number(paragraph, "ind", "hanging") + DocxXml.number(paragraph, "ind", "firstLine");
    }

    /** The picture before a task, or otherwise the text before it. */
    private static String box(DocxXml docx, Element markerAndText, String task) {
        Element blip = DocxXml.first(markerAndText, "blip");
        String text = DocxXml.text(markerAndText);
        return blip != null ? Arrays.toString(docx.media(blip)) : text.substring(0, text.indexOf(task));
    }

    /**
     * The items that are not Word list items: {@link #NOT_WORD_LIST_ITEMS_YET} when exactly the
     * items of that list in this document are not, so the observation is the same in every
     * document that holds some of them; otherwise every such item by name.
     */
    private static String nativeLists(DocxXml docx, List<String> items) {
        List<String> missing = new ArrayList<>();
        for (String item : items) {
            Element paragraph = item(docx, item);
            if (paragraph == null) {
                return "the item is missing: " + item;
            }
            if (!isListItem(docx, paragraph)) {
                missing.add(item);
            }
        }
        if (missing.isEmpty()) {
            return null;
        }
        return missing.equals(items.stream().filter(NOT_WORD_LIST_ITEMS_YET::contains).toList())
                ? "the items not Word list items are exactly this document's share of the bulleted items and "
                + "the items of a loose list with more than a paragraph: " + String.join(" | ", NOT_WORD_LIST_ITEMS_YET)
                : "not Word list items: " + String.join(" | ", missing);
    }

    /**
     * The number Word shows before each Word list item, read from {@code numbering.xml}: its
     * level's start (or its list's start override), counted on through the items of its list at
     * that level, and started again after an item at a higher level. The level text's
     * placeholders are the numbers of their levels, for example "%2." for the second level, written
     * as decimals (the benchmark's lists are decimal). The numbering is the paragraph's own or its
     * style's, as {@link #isListItem} reads it.
     */
    private static Map<Element, String> wordNumbers(DocxXml docx) throws Exception {
        Map<Element, String> numbers = new HashMap<>();
        if (!docx.hasEntry("word/numbering.xml")) {
            return numbers;
        }
        Element numbering = docx.root("word/numbering.xml");
        Map<String, Element> abstracts = new HashMap<>();
        for (Element abstractNum : DocxXml.children(numbering, "abstractNum")) {
            abstracts.put(DocxXml.attribute(abstractNum, "abstractNumId"), abstractNum);
        }
        Map<String, Element> nums = new HashMap<>();
        for (Element num : DocxXml.children(numbering, "num")) {
            nums.put(DocxXml.attribute(num, "numId"), num);
        }
        Map<String, Integer[]> counters = new HashMap<>();
        for (Element paragraph : docx.paragraphs()) {
            Element numPr = DocxXml.first(DocxXml.first(paragraph, "pPr"), "numPr");
            if (numPr == null) {
                numPr = DocxXml.first(docx.style(paragraph), "numPr");
            }
            String numId = DocxXml.value(numPr, "numId");
            Element num = nums.get(numId);
            int ilvl = DocxXml.number(numPr, "ilvl", "val");
            if (num == null || ilvl < 0 || ilvl > 8) {
                continue;
            }
            Element abstractNum = abstracts.get(DocxXml.value(num, "abstractNumId"));
            Integer[] counter = counters.computeIfAbsent(numId, id -> new Integer[9]);
            counter[ilvl] = counter[ilvl] == null ? start(abstractNum, num, ilvl) : counter[ilvl] + 1;
            Arrays.fill(counter, ilvl + 1, counter.length, null);
            String text = DocxXml.value(wordLevel(abstractNum, ilvl), "lvlText");
            for (int level = 0; text != null && level <= ilvl; level++) {
                text = text.replace("%" + (level + 1), String.valueOf(counter[level] == null
                        ? start(abstractNum, num, level) : counter[level]));
            }
            numbers.put(paragraph, text);
        }
        return numbers;
    }

    private static int start(Element abstractNum, Element num, int ilvl) {
        for (Element override : DocxXml.children(num, "lvlOverride")) {
            if (String.valueOf(ilvl).equals(DocxXml.attribute(override, "ilvl"))
                    && DocxXml.first(override, "startOverride") != null) {
                return Integer.parseInt(DocxXml.value(override, "startOverride"));
            }
        }
        String start = DocxXml.value(wordLevel(abstractNum, ilvl), "start");
        return start == null ? 0 : Integer.parseInt(start);
    }

    private static Element wordLevel(Element abstractNum, int ilvl) {
        for (Element level : DocxXml.children(abstractNum, "lvl")) {
            if (String.valueOf(ilvl).equals(DocxXml.attribute(level, "ilvl"))) {
                return level;
            }
        }
        return null;
    }

    /**
     * The distance between two items or code lines in points, as far as it is fixed in the file,
     * or {@code null}. Word decides the height of a line that has no exact height, so that adds
     * nothing.
     */
    private static Double step(Element first, Element second) {
        if (first == null || second == null) {
            return null;
        }
        Element from = markerAndText(first);
        Element to = markerAndText(second);
        int twips = from == first ? spacing(first, "after") : 0;
        for (Node node = from.getNextSibling(); node != null; node = node.getNextSibling()) {
            if (node == to) {
                return (twips + (to == second ? spacing(to, "before") + exactLine(to) : height(to))) / 20.0;
            }
            twips += node instanceof Element between ? height(between) : 0;
        }
        return null;
    }

    /** The height of a paragraph, or of a table as its tallest cells. Anything else adds nothing. */
    private static int height(Element block) {
        if (block.getLocalName().equals("p")) {
            return spacing(block, "before") + exactLine(block) + spacing(block, "after");
        }
        return DocxXml.children(block, "tr").stream().mapToInt(row -> DocxXml.children(row, "tc").stream()
                .mapToInt(cell -> DocxXml.children(cell, "p").stream().mapToInt(DocxChecks::height).sum())
                .max().orElse(0)).sum();
    }

    private static int spacing(Element paragraph, String side) {
        return DocxXml.number(DocxXml.first(paragraph, "pPr"), "spacing", side);
    }

    private static int exactLine(Element paragraph) {
        Element spacing = DocxXml.first(DocxXml.first(paragraph, "pPr"), "spacing");
        return "exact".equals(DocxXml.attribute(spacing, "lineRule"))
                ? Integer.parseInt(DocxXml.attribute(spacing, "line")) : 0;
    }

    /** The part of the hanging-indent check that reads DOCX. It looks at indents, not at Word's layout. */
    static String hangingIndent(DocxXml docx) {
        for (String[] item : PdfChecks.HANGING_ITEMS) {
            Element first = item(docx, item[1]);
            Element next = item(docx, item[2]);
            if (first == null || next == null || !DocxXml.text(markerAndText(first)).startsWith(item[0])
                    && !isListItem(docx, first)) {
                return "the item is not in the document";
            }
            int number = markerStart(first);
            int text = left(first);
            // Without an indent of its own, the text starts right after the number, wherever that
            // ends, and its further lines start under the number.
            if (number == text && left(next) != number) {
                return "the item text has no indent of its own";
            }
            String problem = number == text ? PdfChecks.hangingIndent(number / 20.0, Double.NaN, left(next) / 20.0)
                    : PdfChecks.hangingIndent(number / 20.0, text / 20.0, left(next) / 20.0);
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }

    // ---- quotes and code ----

    private void quotesAndCode() {
        on("docx.quotes", "a quote is in a shaded cell and a nested quote is in a cell inside it", docx -> {
            Element outer = docx.paragraph("This is the first level");
            Element inner = docx.paragraph("This is a nested quotation");
            if (outer == null || inner == null) {
                return "a quote is missing";
            }
            return DocxXml.depth(outer, "tbl") == 1 && DocxXml.depth(inner, "tbl") == 2
                    && isShadedCell(outer) && isShadedCell(inner) ? null : "the quotes are not nested shaded cells";
        }, WHOLE, 3);
        BenchmarkCheck lines = check("docx.code-lines", Reads.STRUCTURE,
                "each code line is a paragraph with its exact text, and empty lines are kept");
        for (int number : new int[]{WHOLE, 4, 9}) {
            List<BenchmarkSource.Code> blocks = BenchmarkSource.codeBlocks(renders.source(number)).stream()
                    .filter(c -> !c.language().equals("mermaid")).toList();
            lines.on(renders.docx(number), docx -> codeLines(docx, blocks));
        }
        check("docx.code-line-spacing", Reads.STRUCTURE,
                "code lines are at least one font size apart (pinned fonts)")
                .on(renders.docxWithPinnedFonts(WHOLE, 4), docx -> {
                    Element first = docx.paragraph("d.id,");
                    Element second = docx.paragraph("d.title,");
                    if (first == null || second == null) {
                        return "the lines are missing";
                    }
                    return exactLine(second) == 0 ? null : PdfChecks.lineSpacing(step(first, second), size(docx, second));
                });
    }

    private static boolean isShadedCell(Element paragraph) {
        Element cell = (Element) paragraph.getParentNode();
        return cell.getLocalName().equals("tc") && DocxXml.children(cell, "tcPr").stream()
                .anyMatch(DocxChecks::isShaded);
    }

    private static String codeLines(DocxXml docx, List<BenchmarkSource.Code> blocks) {
        List<String> paragraphs = docx.paragraphs().stream()
                .map(p -> DocxXml.text(p).replace((char) 0xA0, ' ').stripTrailing()).toList();
        for (BenchmarkSource.Code block : blocks) {
            List<String> lines = block.lines().stream().map(String::stripTrailing).toList();
            if (java.util.Collections.indexOfSubList(paragraphs, lines) < 0) {
                return "a code block is not kept line by line: " + lines.get(0);
            }
        }
        return null;
    }

    /** The font size in points of the first run, or of the document defaults. */
    private static double size(DocxXml docx, Element paragraph) throws Exception {
        int halfPoints = DocxXml.number(DocxXml.first(paragraph, "r"), "sz", "val");
        if (halfPoints == 0) {
            halfPoints = DocxXml.number(DocxXml.first(docx.root("word/styles.xml"), "docDefaults"), "sz", "val");
        }
        return halfPoints / 2.0;
    }

    // ---- tables ----

    private void tables() {
        Observer<DocxXml> section5 = docx -> {
            String[][] tables = {{"6", "Product", "Quantity", "Unit Price", "Total"},
                    {"4", "Left aligned", "Center aligned", "Right aligned"},
                    {"6", "Feature", "Description", "Status"}, {"5", "ID", "Description", "Notes"}};
            for (String[] table : tables) {
                String problem = shape(docx, Integer.parseInt(table[0]),
                        Arrays.asList(table).subList(1, table.length));
                if (problem != null) {
                    return problem;
                }
            }
            return null;
        };
        check("docx.tables", Reads.STRUCTURE, "each Markdown table is a Word table with all its rows and columns")
                .on(renders.docx(WHOLE, 5), section5)
                .on(renders.docx(WHOLE, 8), docx -> shape(docx, 41, TABLE_8_HEADER))
                .on(renders.docx(WHOLE, 9), docx -> shape(docx, 4, NESTED_TABLE_HEADER));
        on("docx.table-header-repeated", "the header row of the long table is marked to repeat", docx -> {
            Element table = docx.table(TABLE_8_HEADER);
            if (table == null) {
                return "the table is missing";
            }
            return DocxXml.isOn(DocxXml.children(table, "tr").get(0), "tblHeader") ? null
                    : "the header row is not marked to repeat";
        }, WHOLE, 8);
        on("docx.table-column-widths", "the ID column is narrower than the Description column", docx -> {
            Element table = docx.table(TABLE_8_HEADER);
            List<Element> columns = DocxXml.all(DocxXml.first(table, "tblGrid"), "gridCol");
            return columns.size() != 5 ? "the table has no grid of five columns" : PdfChecks.columnWidths(
                    Integer.parseInt(DocxXml.attribute(columns.get(0), "w")) / 20.0,
                    Integer.parseInt(DocxXml.attribute(columns.get(4), "w")) / 20.0);
        }, WHOLE, 8);
        on("docx.table-alignment", "columns are left-aligned, centred and right-aligned", docx -> {
            Element table = docx.table(List.of("Left aligned", "Center aligned", "Right aligned"));
            if (table == null) {
                return "the table is missing";
            }
            for (Element row : DocxXml.children(table, "tr")) {
                List<String> actual = DocxXml.children(row, "tc").stream()
                        .map(c -> DocxXml.value(DocxXml.first(c, "pPr"), "jc")).toList();
                if (!actual.equals(List.of("left", "center", "right"))) {
                    return "the alignment is " + actual;
                }
            }
            return null;
        }, WHOLE, 5);
        on("docx.tables-fit", "every table and panel is inside the text area, apart from a table in a list", docx -> {
            Element nested = docx.table(NESTED_TABLE_HEADER);
            for (Element table : docx.tables()) {
                if (table != nested && DocxXml.depth(table, "tbl") == 0
                        && (start(table) < -10 || end(table) > textWidth(docx) + 10)) {
                    return "outside the text area: the table with " + DocxXml.text(DocxXml.first(table, "tc"));
                }
            }
            return null;
        }, EVERYTHING);
        on("docx.table-in-list-item", "the table in the list starts at or after the item and ends inside the text area",
                docx -> {
                    Element table = docx.table(NESTED_TABLE_HEADER);
                    Element item = docx.paragraphs().stream()
                            .filter(p -> DocxXml.text(p).endsWith("Document generation"))
                            .reduce((a, b) -> b).orElse(null);
                    if (table == null || item == null) {
                        return "the table or its item is missing";
                    }
                    if (start(table) < markerStart(item) - 10) {
                        return "the table starts before its list item";
                    }
                    return end(table) > textWidth(docx) + 10 ? "the table ends outside the text area" : null;
                }, WHOLE, 9);
        check("docx.table-cell-line-spacing", Reads.STRUCTURE,
                "lines in a cell are at least one font size apart (pinned fonts)")
                .on(renders.docxWithPinnedFonts(WHOLE, 5), docx -> {
                    Element cell = docx.paragraph("This is a deliberately long description");
                    if (cell == null) {
                        return "the cell text is missing";
                    }
                    return exactLine(cell) == 0 ? null
                            : PdfChecks.lineSpacing(exactLine(cell) / 20.0, size(docx, cell));
                });
    }

    private static String shape(DocxXml docx, int rows, List<String> header) {
        Element table = docx.table(header);
        if (table == null) {
            return "missing: the table with " + header;
        }
        List<Element> found = DocxXml.children(table, "tr");
        boolean columns = found.stream().allMatch(r -> DocxXml.children(r, "tc").size() == header.size());
        return found.size() == rows && columns ? null : "missing rows or columns: the table with " + header;
    }

    /**
     * Where the cells start. The files set no compatibility mode, so Word measures {@code tblInd}
     * to the text of the first cell, not to its edge.
     */
    private static int start(Element table) {
        Element indent = DocxXml.first(DocxXml.first(table, "tblPr"), "tblInd");
        return indent == null ? 0 : Integer.parseInt(DocxXml.attribute(indent, "w"))
                - DocxXml.number(DocxXml.first(table, "tcMar"), "left", "w");
    }

    private static int end(Element table) {
        return start(table) + DocxXml.number(DocxXml.first(table, "tblPr"), "tblW", "w");
    }

    private static int textWidth(DocxXml docx) {
        Element section = DocxXml.first(docx.body(), "sectPr");
        return DocxXml.number(section, "pgSz", "w") - DocxXml.number(section, "pgMar", "left")
                - DocxXml.number(section, "pgMar", "right");
    }

    // ---- images ----

    private void images() {
        on("docx.images", "both images have the right proportions and are no wider than the text area", docx -> {
            for (int[] size : new int[][]{{1200, 750}, {32, 32}}) {
                Element image = image(docx, size[0]);
                if (image == null) {
                    return "missing: the image that is " + size[0] + " pixels wide";
                }
                String problem = PdfChecks.proportions(size, points(image, "cx"), points(image, "cy"),
                        textWidth(docx) / 20.0);
                if (problem != null) {
                    return problem;
                }
            }
            return null;
        }, WHOLE, 6);
        on("docx.small-image-size", "the small image is not enlarged", docx -> {
            Element image = image(docx, 32);
            return image == null ? "the small image is missing" : PdfChecks.smallImage(points(image, "cx"),
                    renders.theme().tokens().page().contentWidth());
        }, WHOLE, 6);
        String landscape = renders.block("### Landscape Image", "### Small Image");
        check("docx.landscape-image-space", Reads.STRUCTURE,
                "there is no large empty space around the landscape image. It is rendered with its heading and "
                        + "caption only, so that no page break falls between them"
        ).on(renders.docxOfBlock("landscape image", landscape), docx -> {
            Element image = image(docx, 1200);
            List<Element> paragraphs = docx.paragraphs();
            int at = image == null ? -1 : paragraphs.indexOf(paragraphs.stream()
                    .filter(p -> DocxXml.all(p, "drawing").contains(image)).findFirst().orElse(null));
            if (at < 1 || at + 1 >= paragraphs.size()) {
                return "the image, its heading or its caption is missing";
            }
            Element paragraph = paragraphs.get(at);
            int above = spacing(paragraphs.get(at - 1), "after") + spacing(paragraph, "before");
            int below = spacing(paragraph, "after") + spacing(paragraphs.get(at + 1), "before");
            return PdfChecks.space(above > 720, below > 720);
        });
        on("docx.image-alt-text", "each image has its Markdown alt text", docx -> {
            List<String> actual = new ArrayList<>();
            for (int width : new int[]{1200, 32}) {
                actual.add(DocxXml.attribute(DocxXml.first(image(docx, width), "docPr"), "descr"));
            }
            return actual.equals(List.of("Landscape photograph", "GitHub logo")) ? null
                    : "the alt texts are " + actual;
        }, WHOLE, 6);
    }

    /** The drawing of the picture with this pixel width, or {@code null}. */
    private static Element image(DocxXml docx, int pixelWidth) throws IOException {
        for (Element drawing : DocxXml.all(docx.body(), "drawing")) {
            Element blip = DocxXml.first(drawing, "blip");
            byte[] media = blip == null ? null : docx.media(blip);
            BufferedImage picture = media == null ? null : ImageIO.read(new ByteArrayInputStream(media));
            if (picture != null && picture.getWidth() == pixelWidth) {
                return drawing;
            }
        }
        return null;
    }

    private static double points(Element drawing, String side) {
        return Long.parseLong(DocxXml.attribute(DocxXml.first(drawing, "extent"), side)) / 12700.0;
    }

    // ---- extensions ----

    private void extensions() {
        on("docx.underline-tag", "<u> underlines its text", docx -> tag(docx, "underlined text",
                r -> DocxXml.isOn(r, "u"), "the text is not underlined", "<u>", "</u>"), WHOLE, 7);
        on("docx.mark-tag", "<mark> highlights its text", docx -> tag(docx, "Highlighted text",
                r -> DocxXml.isOn(r, "highlight") || isShaded(r), "the text is not highlighted",
                "<mark>", "</mark>"), WHOLE, 7);
        on("docx.sub-tag", "<sub> is a Word subscript",
                docx -> script(docx, "sub", "H2O", 1, "subscript"), WHOLE, 7);
        on("docx.sup-tag", "<sup> is a Word superscript",
                docx -> script(docx, "sup", "x2", 1, "superscript"), WHOLE, 7);
        on("docx.inline-formula", "the inline formula is a formula or a picture", docx -> {
            Element line = docx.paragraph("Inline formula:");
            if (line == null) {
                return "the text before the formula is missing";
            }
            String text = DocxXml.text(line);
            if (text.contains(PdfChecks.INLINE_FORMULA)) {
                return "shown as source";
            }
            if (text.contains("$")) {
                return "part of the source is shown";
            }
            String rest = text.replace("Inline formula:", "").replace(".", "");
            return !rest.isBlank() || hasObject(line) ? null : "nothing is in its place";
        }, WHOLE, 7);
        on("docx.block-formula", "the block formula is a formula or a picture", docx -> {
            List<Element> between = between(docx, "Inline formula:", "Footnotes");
            String text = text(between);
            if (text.contains(BenchmarkSource.compact("$$" + PdfChecks.BLOCK_FORMULA + "$$"))) {
                return "shown as source";
            }
            if (text.contains("$$") || text.contains("\\frac") || text.contains("\\sqrt")) {
                return "part of the source is shown";
            }
            return !text.isEmpty() || between.stream().anyMatch(DocxChecks::hasObject) ? null
                    : "nothing is in its place";
        }, WHOLE, 7);
        on("docx.mermaid", "the Mermaid diagram is a drawing", docx -> {
            String source = BenchmarkSource.codeBlocks(renders.source(7)).stream()
                    .filter(c -> c.language().equals("mermaid")).findFirst().orElseThrow().text();
            List<Element> between = between(docx, "Mermaid Diagram", "Inline HTML");
            String text = text(between);
            if (text.contains(BenchmarkSource.compact(source))) {
                return "shown as source";
            }
            if (text.contains("flowchart") || text.contains("-->")) {
                return "part of the source is shown";
            }
            return between.stream().anyMatch(DocxChecks::hasObject) ? null : "nothing is drawn in its place";
        }, WHOLE, 7);
        on("docx.footnote-text", "the footnote text is kept, and its sentence refers to it", docx -> {
            Element sentence = docx.paragraph("accurate layout calculations.");
            if (sentence == null) {
                return "the sentence is missing";
            }
            if (DocxXml.first(sentence, "footnoteReference") != null) {
                return docx.hasEntry("word/footnotes.xml")
                        && DocxXml.text(docx.root("word/footnotes.xml")).contains(PdfChecks.FOOTNOTE)
                        ? null : "the footnote text is missing";
            }
            Element note = docx.paragraph(PdfChecks.FOOTNOTE);
            if (note == null) {
                return "the footnote text is missing";
            }
            List<String> bookmarks = DocxXml.all(note, "bookmarkStart").stream()
                    .map(b -> DocxXml.attribute(b, "name")).toList();
            return DocxXml.all(sentence, "hyperlink").stream()
                    .anyMatch(l -> bookmarks.contains(DocxXml.attribute(l, "anchor")))
                    ? null : "the sentence does not refer to the footnote";
        }, WHOLE, 7);
        on("docx.native-footnote", "the footnote is a Word footnote", docx ->
                DocxXml.first(docx.body(), "footnoteReference") != null ? null
                        : "there is no Word footnote reference", WHOLE, 7);
        on("docx.admonitions", "both admonitions have a title and a background", docx -> {
            for (String[] admonition : new String[][]{{"Note", "This is an informational note."},
                    {"Warning", "This section tests support for Markdown extensions."}}) {
                Element text = docx.paragraph(admonition[1]);
                if (text == null || !isShadedCell(text) || !DocxXml.text((Element) text.getParentNode())
                        .strip().startsWith(admonition[0])) {
                    return "no title or no background: " + admonition[1];
                }
            }
            return null;
        }, WHOLE, 7);
    }

    private static String tag(DocxXml docx, String text, Predicate<Element> formatted, String problem,
                              String... tags) {
        Element paragraph = docx.paragraph(text);
        if (paragraph == null) {
            return "the text is missing";
        }
        String shown = PdfChecks.shownTags(DocxXml.text(paragraph), tags);
        if (shown != null) {
            return shown;
        }
        return runs(paragraph, text, formatted) ? null : problem;
    }

    private static String script(DocxXml docx, String tag, String text, int offset, String position) {
        Element paragraph = docx.paragraph("O and x");
        if (paragraph == null) {
            return "the text is missing";
        }
        String actual = DocxXml.text(paragraph);
        String shown = PdfChecks.shownTags(actual, "<" + tag + ">", "</" + tag + ">");
        if (shown != null) {
            return shown;
        }
        int at = actual.indexOf(text) + offset;
        return actual.contains(text)
                && runs(paragraph, at, at + 1, r -> position.equals(DocxXml.value(r, "vertAlign")))
                ? null : "the 2 is not a " + position;
    }

    private static boolean hasObject(Element element) {
        return List.of("oMath", "drawing", "pict", "object").stream()
                .anyMatch(name -> DocxXml.first(element, name) != null);
    }

    /** The paragraphs between two others. It is empty if either is missing. */
    private static List<Element> between(DocxXml docx, String before, String after) {
        List<Element> paragraphs = docx.paragraphs();
        int from = paragraphs.indexOf(docx.paragraph(before));
        for (int to = from + 1; from >= 0 && to < paragraphs.size(); to++) {
            if (DocxXml.text(paragraphs.get(to)).equals(after)) {
                return paragraphs.subList(from + 1, to);
            }
        }
        return List.of();
    }

    private static String text(List<Element> paragraphs) {
        StringBuilder out = new StringBuilder();
        paragraphs.forEach(p -> out.append(BenchmarkSource.compact(DocxXml.text(p))));
        return out.toString();
    }
}
