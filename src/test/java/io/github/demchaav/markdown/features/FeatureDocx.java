package io.github.demchaav.markdown.features;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The parts of a DOCX the checks read: the paragraphs of {@code word/document.xml} in order, with
 * their style, text, line breaks, links, bookmarks and pictures; its tables and rows; and the
 * package's relationships, media and fonts. It reads the OOXML, not how Word shows it.
 */
final class FeatureDocx {

    private static final Pattern PARAGRAPH = Pattern.compile("<w:p[ >].*?</w:p>|<w:p/>", Pattern.DOTALL);
    private static final Pattern TEXT = Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>|<w:tab/>|<w:br/>|<w:br [^>]*/>");
    private static final Pattern CELL_TAG = Pattern.compile("<w:tc>|</w:tc>");
    private static final Pattern STYLE = Pattern.compile("<w:pStyle w:val=\"([^\"]+)\"");
    private static final Pattern ANCHOR = Pattern.compile("<w:hyperlink [^>]*?w:anchor=\"([^\"]+)\"");
    private static final Pattern EXTERNAL = Pattern.compile("<w:hyperlink [^>]*?r:id=\"([^\"]+)\"");
    private static final Pattern BOOKMARK = Pattern.compile("<w:bookmarkStart [^>]*?w:name=\"([^\"]+)\"");
    private static final Pattern PICTURE = Pattern.compile("<a:blip [^>]*?r:embed=\"([^\"]+)\"");
    private static final Pattern TABLE_TAG = Pattern.compile("<w:tbl>|</w:tbl>|<w:tr(?=[ >])|</w:tr>");
    private static final Pattern LEFT_BORDER = Pattern.compile("<w:left [^>]*?w:color=\"([0-9A-Fa-f]{6})\"");
    private static final Pattern NUM = Pattern.compile(
            "<w:num w:numId=\"(\\d+)\"[^>]*>.*?<w:abstractNumId w:val=\"(\\d+)\"", Pattern.DOTALL);
    private static final Pattern ABSTRACT = Pattern.compile(
            "<w:abstractNum [^>]*?w:abstractNumId=\"(\\d+)\".*?</w:abstractNum>", Pattern.DOTALL);
    private static final Pattern NUM_PR = Pattern.compile(
            "<w:numPr><w:ilvl w:val=\"(\\d+)\"/><w:numId w:val=\"(\\d+)\"/></w:numPr>");
    private static final Pattern RELATIONSHIP = Pattern.compile("<Relationship [^>]*?Id=\"([^\"]+)\"[^>]*?Target=\"([^\"]+)\"");

    /** One paragraph: its style (or empty), its text (a tab as {@code \t}, a line break as {@code \n}), and what it holds. */
    record Paragraph(String style, String text, int breaks, List<String> anchors, List<String> externalIds,
                     List<String> bookmarks, List<String> pictures, boolean keepNext) {
    }

    /** One table row: its text, and whether it repeats as a header or may not split across pages. */
    record Row(String text, boolean header, boolean cantSplit) {
    }

    private final String xml;
    private final List<Paragraph> paragraphs = new ArrayList<>();
    private final List<List<Row>> tables = new ArrayList<>();
    private final Map<String, String> relationships = new HashMap<>();
    private final Map<String, byte[]> parts = new HashMap<>();

    private FeatureDocx(String xml) {
        this.xml = xml;
    }

    static FeatureDocx read(byte[] docx) throws IOException {
        Map<String, byte[]> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                parts.put(entry.getName(), zip.readAllBytes());
            }
        }
        byte[] document = parts.get("word/document.xml");
        if (document == null) {
            throw new IOException("no word/document.xml in the DOCX");
        }
        FeatureDocx out = new FeatureDocx(new String(document, StandardCharsets.UTF_8));
        out.parts.putAll(parts);
        out.parse();
        byte[] rels = parts.get("word/_rels/document.xml.rels");
        if (rels != null) {
            Matcher m = RELATIONSHIP.matcher(new String(rels, StandardCharsets.UTF_8));
            while (m.find()) {
                out.relationships.put(m.group(1), unescape(m.group(2)));
            }
        }
        return out;
    }

    private void parse() {
        Matcher p = PARAGRAPH.matcher(xml);
        while (p.find()) {
            String paragraph = p.group();
            Matcher style = STYLE.matcher(paragraph);
            paragraphs.add(new Paragraph(style.find() ? style.group(1) : "", text(paragraph),
                    count(paragraph, "<w:br/>") + count(paragraph, "<w:br "), all(ANCHOR, paragraph),
                    all(EXTERNAL, paragraph), all(BOOKMARK, paragraph), all(PICTURE, paragraph),
                    paragraph.contains("<w:keepNext")));
        }
        Matcher tag = TABLE_TAG.matcher(xml);
        List<Integer> open = new ArrayList<>();
        List<List<int[]>> rowsOf = new ArrayList<>();
        List<Integer> rowStart = new ArrayList<>();
        List<Integer> order = new ArrayList<>();
        List<List<Row>> found = new ArrayList<>();
        while (tag.find()) {
            switch (tag.group()) {
                case "<w:tbl>" -> {
                    open.add(tag.start());
                    rowsOf.add(new ArrayList<>());
                    rowStart.add(-1);
                    order.add(found.size());
                    found.add(null);
                }
                case "</w:tbl>" -> {
                    int last = open.size() - 1;
                    List<Row> rows = new ArrayList<>();
                    for (int[] span : rowsOf.get(last)) {
                        rows.add(row(xml.substring(span[0], span[1])));
                    }
                    found.set(order.get(last), rows);
                    open.remove(last);
                    rowsOf.remove(last);
                    rowStart.remove(last);
                    order.remove(last);
                }
                case "</w:tr>" -> {
                    int last = open.size() - 1;
                    rowsOf.get(last).add(new int[]{rowStart.get(last), tag.end()});
                }
                default -> rowStart.set(open.size() - 1, tag.start());
            }
        }
        tables.addAll(found);
    }

    /** A row's text (nested tables included) and its own row properties. */
    private static Row row(String row) {
        int head = row.indexOf('>') + 1;
        String properties = row.startsWith("<w:trPr>", head) ? row.substring(head, row.indexOf("</w:trPr>", head)) : "";
        return new Row(text(row), properties.contains("<w:tblHeader"), properties.contains("<w:cantSplit"));
    }

    List<Paragraph> paragraphs() {
        return paragraphs;
    }

    /** Every table in the order it opens, each with its own rows; a row's text includes the tables it holds. */
    List<List<Row>> tables() {
        return tables;
    }

    /**
     * The colour of the left border of the table cell whose text starts with {@code text} (a
     * callout or alert panel's accent), or {@code null} when the text is not in a cell with one.
     */
    String accentOf(String text) {
        int at = xml.indexOf(">" + text);
        if (at < 0) {
            return null;
        }
        // The innermost cell still open where the text stands; a cell that closed before it is not its panel.
        List<Integer> open = new ArrayList<>();
        Matcher tag = CELL_TAG.matcher(xml.substring(0, at));
        while (tag.find()) {
            if (tag.group().equals("<w:tc>")) {
                open.add(tag.start());
            } else if (!open.isEmpty()) {
                open.remove(open.size() - 1);
            }
        }
        if (open.isEmpty()) {
            return null;
        }
        int cell = open.get(open.size() - 1);
        Matcher left = LEFT_BORDER.matcher(xml.substring(cell, xml.indexOf("</w:tcPr>", cell)));
        return left.find() ? left.group(1) : null;
    }

    /** How many tables are open where the text starting with {@code text} stands, or -1. */
    int depthOf(String text) {
        int at = xml.indexOf(">" + text);
        if (at < 0) {
            return -1;
        }
        String before = xml.substring(0, at);
        return count(before, "<w:tbl>") - count(before, "</w:tbl>");
    }

    /** Every paragraph's text, one paragraph a line. */
    String text() {
        StringBuilder out = new StringBuilder();
        for (Paragraph paragraph : paragraphs) {
            out.append(paragraph.text()).append('\n');
        }
        return out.toString();
    }

    String relationship(String id) {
        return relationships.get(id);
    }

    /** The pixel size of the picture a relationship id points to, as {@code WxH}, or {@code null}. */
    String pictureSize(String id) throws IOException {
        String target = relationships.get(id);
        byte[] bytes = target == null ? null : parts.get("word/" + target);
        if (bytes == null) {
            return null;
        }
        BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
        return image == null ? "unreadable" : image.getWidth() + "x" + image.getHeight();
    }

    /** The package's part names. */
    java.util.Set<String> partNames() {
        return parts.keySet();
    }

    /** A part's text, or {@code ""}. */
    String part(String name) {
        byte[] bytes = parts.get(name);
        return bytes == null ? "" : new String(bytes, StandardCharsets.UTF_8);
    }

    /**
     * The number Word shows before each decimal Word list item, by the item paragraph's text: its
     * level's start, counted on through the items of its list at that level and started again
     * after an item at a higher level, written as the level text says ({@code %1.} gives
     * {@code 7.}). Items of a bulleted level are left out.
     */
    Map<String, String> wordNumbers() {
        Map<String, String> numbers = new HashMap<>();
        String numbering = part("word/numbering.xml");
        if (numbering.isEmpty()) {
            return numbers;
        }
        Map<String, String> abstractOf = new HashMap<>();
        Matcher num = NUM.matcher(numbering);
        while (num.find()) {
            abstractOf.put(num.group(1), num.group(2));
        }
        Map<String, String> abstracts = new HashMap<>();
        Matcher definition = ABSTRACT.matcher(numbering);
        while (definition.find()) {
            abstracts.put(definition.group(1), definition.group());
        }
        Map<String, int[][]> counters = new HashMap<>();
        Matcher p = PARAGRAPH.matcher(xml);
        while (p.find()) {
            Matcher numPr = NUM_PR.matcher(p.group());
            if (!numPr.find()) {
                continue;
            }
            int ilvl = Integer.parseInt(numPr.group(1));
            String numId = numPr.group(2);
            Matcher level = Pattern.compile("<w:lvl w:ilvl=\"" + ilvl + "\".*?</w:lvl>", Pattern.DOTALL)
                    .matcher(abstracts.getOrDefault(abstractOf.get(numId), ""));
            if (!level.find()) {
                continue;
            }
            String lvl = level.group();
            // per level: [0] the number, [1] whether the level has started (a list may start at 0)
            int[][] counter = counters.computeIfAbsent(numId, id -> new int[9][2]);
            counter[ilvl][0] = counter[ilvl][1] == 0 ? value(lvl, "start") : counter[ilvl][0] + 1;
            counter[ilvl][1] = 1;
            for (int deeper = ilvl + 1; deeper < counter.length; deeper++) {
                counter[deeper][1] = 0;
            }
            if (lvl.contains("<w:numFmt w:val=\"decimal\"/>")) {
                numbers.put(text(p.group()), unescape(attribute(lvl, "lvlText"))
                        .replace("%" + (ilvl + 1), Integer.toString(counter[ilvl][0])));
            }
        }
        return numbers;
    }

    private static int value(String xml, String element) {
        return Integer.parseInt(attribute(xml, element));
    }

    private static String attribute(String xml, String element) {
        Matcher m = Pattern.compile("<w:" + element + " w:val=\"([^\"]*)\"").matcher(xml);
        return m.find() ? m.group(1) : "0";
    }

    private static String text(String xml) {
        StringBuilder out = new StringBuilder();
        Matcher m = TEXT.matcher(xml);
        while (m.find()) {
            if (m.group(1) != null) {
                out.append(unescape(m.group(1)));
            } else {
                out.append(m.group().startsWith("<w:tab") ? '\t' : '\n');
            }
        }
        return out.toString();
    }

    private static List<String> all(Pattern pattern, String xml) {
        List<String> out = new ArrayList<>();
        Matcher m = pattern.matcher(xml);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static int count(String xml, String token) {
        int count = 0;
        for (int at = xml.indexOf(token); at >= 0; at = xml.indexOf(token, at + 1)) {
            count++;
        }
        return count;
    }

    private static String unescape(String text) {
        return text.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&");
    }
}
