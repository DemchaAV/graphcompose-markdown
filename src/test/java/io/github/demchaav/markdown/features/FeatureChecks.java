package io.github.demchaav.markdown.features;

import io.github.demchaav.markdown.benchmark.BenchmarkCheck;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Reads;
import io.github.demchaav.markdown.features.FeatureDocx.Paragraph;
import io.github.demchaav.markdown.features.FeatureDocx.Row;
import io.github.demchaav.markdown.features.FeaturePdf.Glyph;
import io.github.demchaav.markdown.features.FeaturePdf.Link;
import io.github.demchaav.markdown.features.FeaturePdf.Spot;
import io.github.demchaav.markdown.features.FeatureRenders.Theme;

import javax.imageio.ImageIO;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Every check of the feature benchmark. Each states what the Markdown of
 * {@code feature-benchmark.md} (or {@code tall-row.md}) asks for, and describes a failure the
 * same way in every rendering it looks at, so that one known-failure file can list it.
 */
final class FeatureChecks {

    /** The headings of the main document, in order: level and text. */
    static final List<Heading> HEADINGS = List.of(
            new Heading(1, "Feature Benchmark"),
            new Heading(2, "1. Links and Anchors"),
            new Heading(3, "Install & Run"),
            new Heading(3, "Install & Run"),
            new Heading(3, "Heading with a link"),
            new Heading(2, "2. Lists and Tasks"),
            new Heading(2, "3. Code Fences"),
            new Heading(2, "4. Custom Blocks"),
            new Heading(2, "5. Alerts"),
            new Heading(2, "6. Quotes, Rules and Tables in Blocks"),
            new Heading(2, "7. Footnotes in Blocks"),
            new Heading(2, "8. Images and Alt Text"),
            new Heading(2, "9. Emoji"),
            new Heading(2, "10. Hard Breaks"),
            new Heading(3, "A heading's first line and its second line"),
            new Heading(2, "11. HTML and Characters"),
            new Heading(2, "12. Mixed Scripts"),
            new Heading(2, "13. Punctuation"),
            new Heading(2, "14. A Long Table in a Quote"),
            new Heading(2, "15. Right to Left"));

    /** A heading: its level and its text, a hard break read as a space. */
    record Heading(int level, String text) {
        /** The text its first painted line starts with. */
        String firstLine() {
            int and = text.indexOf(" and its second line");
            return and < 0 ? text : text.substring(0, and);
        }
    }

    /**
     * The callouts in the order they appear, by the colour family their variant asks for: the
     * same letter means the same colour, a different letter a different one.
     */
    private static final Map<String, String> CALLOUT_FAMILIES = new LinkedHashMap<>();

    static {
        CALLOUT_FAMILIES.put("A note callout.", "info");
        CALLOUT_FAMILIES.put("An info callout.", "info");
        CALLOUT_FAMILIES.put("A tip callout.", "success");
        CALLOUT_FAMILIES.put("A success callout.", "success");
        CALLOUT_FAMILIES.put("A warning callout.", "warning");
        CALLOUT_FAMILIES.put("A caution callout.", "warning");
        CALLOUT_FAMILIES.put("An error callout.", "error");
        CALLOUT_FAMILIES.put("A danger callout.", "error");
        CALLOUT_FAMILIES.put("A callout with no variant.", "default");
        CALLOUT_FAMILIES.put("A callout with an unknown variant.", "default");
        CALLOUT_FAMILIES.put("An unknown block type falls back to the callout style.", "default");
    }

    private static final List<String> ALERTS = List.of("A note alert.", "A tip alert.",
            "An important alert with a list and a table:", "A warning alert.", "A caution alert.");

    private static final List<String> ADDRESSES = List.of("https://example.com/docs", "mailto:support@example.com",
            "www.example.org", "https://example.com/heading", "https://example.com/list", "https://example.com/star");

    /** Each hard break: the end of the line before it, and the start of the line after it. */
    private static final List<List<String>> HARD_BREAKS = List.of(
            List.of("A backslash break", "and its second line."),
            List.of("An HTML break", "and its second line."),
            List.of("Two trailing spaces", "and their second line."),
            List.of("An item's first line", "and its second line."),
            List.of("A quote's first line", "and its second line."),
            List.of("A heading's first line", "and its second line"),
            List.of("a cell's first line", "and its second line"),
            List.of("The note's first line", "and its second line."));

    /** The header and first body cells of each small table inside another block. */
    private static final List<List<String>> NESTED_TABLES = List.of(
            List.of("Key", "Value", "inside", "a callout"),
            List.of("Alert", "Table", "row", "one"),
            List.of("Quoted", "Table", "left", "right"),
            List.of("In", "List", "x", "y"));

    private static final int LONG_TABLE_ROWS = 60;
    private static final int TALL_ROW_SENTENCES = 300;
    private static final Pattern NOTE_NUMBER = Pattern.compile("\\[(\\d+)]");

    private FeatureChecks() {
    }

    static List<BenchmarkCheck> run(FeatureRenders renders) {
        List<BenchmarkCheck> checks = new ArrayList<>();
        checks.add(new BenchmarkCheck("render", Reads.RENDER, "every rendering is written")
                .rendered(renders.pdf()).rendered(renders.docx()).rendered(renders.tallRowPdf())
                .rendered(renders.tallRowDocx()));
        pdf(checks, renders);
        docx(checks, renders);
        both(checks, renders);
        tallRow(checks, renders);
        return checks;
    }

    // ------------------------------------------------------------------ PDF

    private static void pdf(List<BenchmarkCheck> checks, FeatureRenders renders) {
        checks.add(new BenchmarkCheck("pdf.text", Reads.EXTRACTED_TEXT,
                "every phrase of the document is in the PDF's text, in order")
                .on(renders.pdf(), pdf -> inOrder(pdf.extractedText(), phrases("pdf")))
                .on(renders.pdfWithFooter(), pdf -> inOrder(pdf.extractedText(), phrases("pdf"))));
        checks.add(new BenchmarkCheck("pdf.outline", Reads.STRUCTURE,
                "the outline lists every heading in order, at its level, pointing at the page it is on")
                .on(renders.pdf(), FeatureChecks::outline));
        checks.add(new BenchmarkCheck("pdf.heading-links", Reads.STRUCTURE,
                "each contents entry and each [text](#slug) link jumps to the page and line of the heading it names; "
                        + "two headings with the same text get their own targets")
                .on(renders.pdf(), FeatureChecks::headingLinks));
        checks.add(new BenchmarkCheck("pdf.external-links", Reads.STRUCTURE,
                "a bare address, an email address, a www address and the links in a heading, a list item and "
                        + "around an emoji are links to their addresses")
                .on(renders.pdf(), pdf -> missingAddresses(pdf.links().stream()
                        .map(Link::uri).filter(u -> u != null).toList())));
        checks.add(new BenchmarkCheck("pdf.footnotes", Reads.STRUCTURE,
                "each footnote marker jumps to its note, and each note jumps back to its marker")
                .on(renders.pdf(), FeatureChecks::pdfFootnotes));
        checks.add(new BenchmarkCheck("pdf.callouts", Reads.POSITIONS,
                "each ::: block stands on a panel in its variant's colour: note and info alike, tip and success "
                        + "alike, warning and caution alike, error and danger alike, these four distinct; no variant, "
                        + "an unknown variant and an unknown type in the default callout colour, distinct from the four")
                .on(renders.pdf(), pdf -> families(pdf, "panel")));
        checks.add(new BenchmarkCheck("pdf.nested-blocks", Reads.POSITIONS,
                "a ::: block nested twice is drawn inside its parents, and the rule, table, list and code inside "
                        + "the outer block are drawn inside it")
                .on(renders.pdf(), FeatureChecks::nestedBlocks));
        checks.add(new BenchmarkCheck("pdf.alerts", Reads.POSITIONS,
                "each of the five alerts has its title and a panel in its own colour")
                .on(renders.pdf(), FeatureChecks::pdfAlerts));
        checks.add(new BenchmarkCheck("pdf.tables-in-blocks", Reads.POSITIONS,
                "a table inside a ::: block, an alert, a quote and a list keeps its columns side by side and its "
                        + "body row under its header")
                .on(renders.pdf(), FeatureChecks::nestedTables));
        checks.add(new BenchmarkCheck("pdf.long-table", Reads.PAGES,
                "the long table in a quote keeps its 60 rows once each, in order, across more than one page, "
                        + "with its header row at the top of every page it is on")
                .on(renders.pdf(), FeatureChecks::longTable));
        checks.add(new BenchmarkCheck("pdf.headings-kept", Reads.PAGES,
                "no heading is the last line on its page")
                .on(renders.pdf(), FeatureChecks::headingsKept));
        checks.add(new BenchmarkCheck("pdf.section-pages", Reads.PAGES,
                "each numbered section starts on its recorded page (a section that moves is a layout change to review)")
                .on(renders.pdf(), FeatureChecks::sectionPages));
        checks.add(new BenchmarkCheck("pdf.hard-breaks", Reads.POSITIONS,
                "each hard break (backslash, <br>, two spaces) starts a new line, in a paragraph, a list item, "
                        + "a quote, a heading, a table cell and a footnote")
                .on(renders.pdf(), FeatureChecks::hardBreaks));
        checks.add(new BenchmarkCheck("pdf.images", Reads.POSITIONS,
                "each picture that can be shown is drawn: the square in a paragraph, a list item and a table "
                        + "cell, and the dot inline in a list item and in a sentence")
                .on(renders.pdf(), pdf -> pictures(countPdfImages(pdf))));
        checks.add(new BenchmarkCheck("pdf.task-boxes", Reads.POSITIONS,
                "each task item, nested ones too, has a box before its text, with a mark only when it is done")
                .on(renders.pdf(), FeatureChecks::taskBoxes));
        checks.add(new BenchmarkCheck("pdf.lists", Reads.POSITIONS,
                "the ordered list counts 7, 8, 9, and each nested item starts right of its parent")
                .on(renders.pdf(), FeatureChecks::lists));
        checks.add(new BenchmarkCheck("pdf.code", Reads.POSITIONS,
                "code from backtick and tilde fences keeps its lines and leading spaces, in a monospaced font")
                .on(renders.pdf(), FeatureChecks::code));
        checks.add(new BenchmarkCheck("pdf.rules-in-blocks", Reads.POSITIONS,
                "a rule inside a quote and inside a ::: block is drawn between the text above and below it")
                .on(renders.pdf(), FeatureChecks::rules));
        checks.add(new BenchmarkCheck("pdf.front-matter", Reads.POSITIONS,
                "the front matter's title, subtitle, author and date are drawn first, above the contents")
                .on(renders.pdf(), FeatureChecks::frontMatter));
        // One check per theme, so that a script lost in one theme is not hidden by the other's listing.
        for (Script script : Script.values()) {
            for (FeatureRenders.Theme theme : FeatureRenders.Theme.values()) {
                checks.add(new BenchmarkCheck("pdf.script." + script.id + "." + theme.label, Reads.DRAWN_CHARACTERS,
                        "every " + script.name + " letter of the mixed-script section is drawn with a glyph, not '?'")
                        .on(List.of(renders.pdf(theme)), pdf -> notDrawn(pdf, script)));
            }
        }
        checks.add(new BenchmarkCheck("pdf.emoji-shortcodes", Reads.DRAWN_CHARACTERS,
                "known :shortcodes: are drawn as emoji, not as their text, also inside a link; an unknown one stays text")
                .on(renders.pdf(), FeatureChecks::shortcodes));
        checks.add(new BenchmarkCheck("pdf.emoji-typed", Reads.DRAWN_CHARACTERS,
                "typed emoji and geometric emoji, in text, a table and code, are drawn, never as '?'")
                .on(renders.pdf(), FeatureChecks::typedEmoji));
        checks.add(new BenchmarkCheck("pdf.emoji-outside-set", Reads.DRAWN_CHARACTERS,
                "an emoji with a skin tone, a keycap and a flag are drawn as emoji, not as '?'")
                .on(renders.pdf(), pdf -> replaced(pdf, "set:", "Geometric")));
        checks.add(new BenchmarkCheck("pdf.footer", Reads.PAGES,
                "with a page-number footer, every page reads 'Page N of M' with its own number and the page count")
                .on(renders.pdfWithFooter(), FeatureChecks::footer));
        checks.add(new BenchmarkCheck("pdf.smart-punctuation", Reads.EXTRACTED_TEXT,
                "with smart punctuation, quotes curl, -- and --- become dashes, ... an ellipsis and the apostrophe "
                        + "curls, while the code span keeps --flag \"x\"")
                .on(renders.pdfWithSmartPunctuation(), pdf -> smartPunctuation(pdf.extractedText())));
    }

    // ------------------------------------------------------------------ DOCX

    private static void docx(List<BenchmarkCheck> checks, FeatureRenders renders) {
        checks.add(new BenchmarkCheck("docx.text", Reads.STRUCTURE,
                "every phrase of the document is in the DOCX's text, in order")
                .on(renders.docx(), docx -> inOrder(docx.text(), phrases("docx"))));
        checks.add(new BenchmarkCheck("docx.headings", Reads.STRUCTURE,
                "each heading is a Word heading of its level, in order, kept with the next paragraph, with a "
                        + "bookmark of its own")
                .on(renders.docx(), FeatureChecks::docxHeadings));
        checks.add(new BenchmarkCheck("docx.heading-links", Reads.STRUCTURE,
                "each contents entry and each [text](#slug) link points at the bookmark of the heading it names")
                .on(renders.docx(), FeatureChecks::docxHeadingLinks));
        checks.add(new BenchmarkCheck("docx.external-links", Reads.STRUCTURE,
                "a bare address, an email address, a www address and the links in a heading, a list item and "
                        + "around an emoji are links to their addresses")
                .on(renders.docx(), docx -> missingAddresses(docx.paragraphs().stream()
                        .flatMap(p -> p.externalIds().stream()).map(docx::relationship).filter(u -> u != null).toList())));
        checks.add(new BenchmarkCheck("docx.footnotes", Reads.STRUCTURE,
                "each footnote marker links to its note's bookmark, and each note links back to its marker's bookmark")
                .on(renders.docx(), FeatureChecks::docxFootnotes));
        checks.add(new BenchmarkCheck("docx.callouts", Reads.STRUCTURE,
                "each ::: block is a panel whose accent is its variant's colour: note and info alike, tip and success "
                        + "alike, warning and caution alike, error and danger alike, these four distinct; no variant, "
                        + "an unknown variant and an unknown type in the default callout colour, distinct from the four")
                .on(renders.docx(), docx -> families(docx)));
        checks.add(new BenchmarkCheck("docx.nested-blocks", Reads.STRUCTURE,
                "a ::: block nested twice is a panel inside its parents' panels")
                .on(renders.docx(), docx -> docx.depthOf("The innermost callout.") > docx.depthOf("The middle callout has a note.")
                        && docx.depthOf("The middle callout has a note.") > docx.depthOf("The outer callout holds")
                        && docx.depthOf("The outer callout holds") > 0 ? null
                        : "nesting depths outer/middle/innermost: " + docx.depthOf("The outer callout holds") + "/"
                        + docx.depthOf("The middle callout has a note.") + "/" + docx.depthOf("The innermost callout.")));
        checks.add(new BenchmarkCheck("docx.alerts", Reads.STRUCTURE,
                "each of the five alerts is a panel with an accent in its own colour")
                .on(renders.docx(), FeatureChecks::docxAlerts));
        checks.add(new BenchmarkCheck("docx.long-table", Reads.STRUCTURE,
                "the long table in a quote keeps its 60 rows once each, in order, and each table piece starts with "
                        + "the header row, marked to repeat on every page")
                .on(renders.docx(), FeatureChecks::docxLongTable));
        checks.add(new BenchmarkCheck("docx.hard-breaks", Reads.STRUCTURE,
                "each hard break is a line break inside its paragraph, in a paragraph, a list item, a quote, a "
                        + "heading, a table cell and a footnote")
                .on(renders.docx(), FeatureChecks::docxHardBreaks));
        checks.add(new BenchmarkCheck("docx.images", Reads.STRUCTURE,
                "each picture that can be shown is embedded: the square in a paragraph, a list item and a table "
                        + "cell, and the dot inline in a list item and in a sentence")
                .on(renders.docx(), docx -> pictures(countDocxImages(docx))));
        checks.add(new BenchmarkCheck("docx.task-boxes", Reads.STRUCTURE,
                "each task item, nested ones too, has a box picture: one for done tasks, another for open ones")
                .on(renders.docx(), FeatureChecks::docxTaskBoxes));
        checks.add(new BenchmarkCheck("docx.list-numbers", Reads.STRUCTURE,
                "the ordered list counts 7, 8, 9, as typed numbers or as Word list numbers")
                .on(renders.docx(), docx -> {
                    Map<String, String> wordNumbers = docx.wordNumbers();
                    List<String> wrong = new ArrayList<>();
                    for (String[] item : new String[][]{{"7.", "Item seven"}, {"8.", "Item eight"}, {"9.", "Item nine"}}) {
                        Paragraph p = paragraph(docx, item[1]);
                        String number = p == null ? "(missing)" : wordNumbers.getOrDefault(p.text(), p.text().split("Item")[0]);
                        if (!number.equals(item[0])) {
                            wrong.add(item[1] + " is numbered '" + number + "'");
                        }
                    }
                    return wrong.isEmpty() ? null : String.join("; ", wrong);
                }));
        checks.add(new BenchmarkCheck("docx.fonts-embedded", Reads.STRUCTURE,
                "the embedded-fonts theme's DOCX embeds the font faces it uses")
                .on(List.of(renders.docx(Theme.EMBEDDED_FONTS)), docx -> {
                    boolean faces = docx.partNames().stream().anyMatch(n -> n.startsWith("word/fonts/"));
                    boolean declared = docx.part("word/fontTable.xml").contains("w:embedRegular");
                    return faces && declared ? null : "font parts " + faces + ", fontTable embeds " + declared;
                }));
        checks.add(new BenchmarkCheck("docx.smart-punctuation", Reads.STRUCTURE,
                "with smart punctuation, quotes curl, -- and --- become dashes, ... an ellipsis and the apostrophe "
                        + "curls, while the code span keeps --flag \"x\"")
                .on(renders.docxWithSmartPunctuation(), docx -> smartPunctuation(docx.text())));
    }

    // ------------------------------------------------------------------ both formats

    private static void both(List<BenchmarkCheck> checks, FeatureRenders renders) {
        checks.add(new BenchmarkCheck("tab-between-words", Reads.POSITIONS_AND_STRUCTURE,
                "a tab between two words keeps them apart")
                .on(renders.pdf(), pdf -> tab(pdf.extractedText()))
                .on(renders.docx(), docx -> tab(docx.text())));
    }

    private static String tab(String text) {
        return normalize(text).contains("a tab here.") ? null
                : normalize(text).contains("a tabhere.") ? "the tab between two words is removed and the words are joined: 'tabhere'"
                : "the sentence with the tab is not in the text";
    }

    // ------------------------------------------------------------------ the tall row

    private static void tallRow(List<BenchmarkCheck> checks, FeatureRenders renders) {
        checks.add(new BenchmarkCheck("pdf.tall-row-drawn", Reads.POSITIONS,
                "every sentence of a table row taller than a page is drawn inside a page, and the rows and "
                        + "paragraph after it follow")
                .on(renders.tallRowPdf(), pdf -> {
                    List<String> problems = new ArrayList<>();
                    for (int i = 1; i <= TALL_ROW_SENTENCES; i++) {
                        Spot spot = pdf.first(String.format(Locale.ROOT, "Sentence %03d keeps", i));
                        if (spot == null) {
                            problems.add(String.format(Locale.ROOT, "sentence %03d of the tall row is not drawn", i));
                            break;
                        }
                        if (spot.y() < 0 || spot.y() > pdf.pageHeight(spot.page())) {
                            problems.add("the tall row's text runs past the bottom edge of its page and is cut off");
                            break;
                        }
                    }
                    for (String after : List.of("last", "The paragraph after the table.")) {
                        if (pdf.first(after) == null) {
                            problems.add("'" + after + "' is not drawn");
                        }
                    }
                    return problems.isEmpty() ? null : String.join("; ", problems);
                }));
        checks.add(new BenchmarkCheck("docx.tall-row", Reads.STRUCTURE,
                "the DOCX keeps every sentence of a table row taller than a page, in a row allowed to break across pages")
                .on(renders.tallRowDocx(), docx -> {
                    List<String> problems = new ArrayList<>();
                    String text = docx.text();
                    for (int i = 1; i <= TALL_ROW_SENTENCES; i++) {
                        if (!text.contains(String.format(Locale.ROOT, "Sentence %03d keeps the tall cell going.", i))) {
                            problems.add("sentence " + i + " is missing");
                            break;
                        }
                    }
                    Row tall = docx.tables().stream().flatMap(List::stream)
                            .filter(r -> r.text().contains("Sentence 001")).findFirst().orElse(null);
                    if (tall == null) {
                        problems.add("no row holds the tall cell");
                    } else if (tall.cantSplit()) {
                        problems.add("the tall row may not split across pages");
                    }
                    return problems.isEmpty() ? null : String.join("; ", problems);
                }));
    }

    // ------------------------------------------------------------------ observers

    /** The expected phrases for one format. */
    static List<String> phrases(String format) {
        List<String> out = new ArrayList<>();
        for (String entry : FeatureSource.entries("expected-text.txt")) {
            int colon = entry.indexOf(':');
            String prefix = colon > 0 ? entry.substring(0, colon) : "";
            if (prefix.equals("pdf") || prefix.equals("docx")) {
                if (prefix.equals(format)) {
                    out.add(entry.substring(colon + 1));
                }
            } else {
                out.add(entry);
            }
        }
        return out;
    }

    static String normalize(String text) {
        return text.replaceAll("[\\s\u00A0]+", " ").strip();
    }

    /** Names the first phrase not found after the ones before it. */
    static String inOrder(String text, List<String> phrases) {
        String haystack = normalize(text);
        int at = 0;
        String previous = "(the start)";
        for (String phrase : phrases) {
            String needle = normalize(phrase);
            int found = haystack.indexOf(needle, at);
            if (found < 0) {
                return "'" + phrase + "' is not in the text after '" + previous + "'"
                        + (haystack.contains(needle) ? " (it is earlier)" : "");
            }
            at = found + needle.length();
            previous = phrase;
        }
        return null;
    }

    private static String outline(FeaturePdf pdf) {
        List<String> expected = HEADINGS.stream().map(h -> h.level() + " " + h.text()).toList();
        List<String> actual = pdf.outline().stream().map(b -> b.level() + " " + b.title()).toList();
        if (!expected.equals(actual)) {
            return "the outline differs from the headings: " + actual;
        }
        List<Spot> places = headingSpots(pdf);
        List<String> wrong = new ArrayList<>();
        for (int i = 0; i < HEADINGS.size(); i++) {
            Spot spot = places.get(i);
            if (spot == null || spot.page() != pdf.outline().get(i).page()) {
                wrong.add("'" + HEADINGS.get(i).text() + "' points at a page it is not on");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /**
     * Where each heading is drawn. A heading's text may also be in the contents and the front
     * matter above it, so the n headings with the same text are the last n places it is drawn.
     */
    static List<Spot> headingSpots(FeaturePdf pdf) {
        List<Spot> out = new ArrayList<>();
        Map<String, Integer> seen = new LinkedHashMap<>();
        for (Heading heading : HEADINGS) {
            long same = HEADINGS.stream().filter(h -> h.firstLine().equals(heading.firstLine())).count();
            int nth = seen.merge(heading.firstLine(), 1, Integer::sum);
            List<Spot> exact = exactLines(pdf, heading.firstLine());
            int index = exact.size() - (int) same + nth - 1;
            out.add(index >= 0 && index < exact.size() ? exact.get(index) : null);
        }
        return out;
    }

    /** The places where a painted line is exactly {@code text}. */
    private static List<Spot> exactLines(FeaturePdf pdf, String text) {
        List<Spot> out = new ArrayList<>();
        for (FeaturePdf.Line line : pdf.lines()) {
            if (line.text().strip().equals(text)) {
                out.add(new Spot(line.page(), line.x(), line.y(), 0, ""));
            }
        }
        return out;
    }

    /** The painted text under a link's box. */
    private static String textUnder(FeaturePdf pdf, Link link) {
        Rectangle2D box = link.box();
        StringBuilder out = new StringBuilder();
        for (Glyph glyph : pdf.glyphs()) {
            if (glyph.page() == link.page() && glyph.x() >= box.getMinX() - 0.5 && glyph.x() < box.getMaxX() - 0.5
                    && glyph.y() >= box.getMinY() - 1 && glyph.y() <= box.getMaxY()) {
                out.append(glyph.text());
            }
        }
        return out.toString().strip();
    }

    private static String headingLinks(FeaturePdf pdf) {
        List<Spot> headings = headingSpots(pdf);
        Map<String, Integer> nth = new LinkedHashMap<>();
        Map<String, String> inText = Map.of(
                "the second Install & Run", "Install & Run#2",
                "the custom blocks", "4. Custom Blocks",
                "the heading with a link", "Heading with a link");
        List<String> wrong = new ArrayList<>();
        int checked = 0;
        for (List<Object> joined : wrappedLinks(pdf)) {
            Link link = (Link) joined.get(0);
            String text = (String) joined.get(1);
            if (NOTE_NUMBER.matcher(text).matches()) {
                continue;
            }
            String target = inText.getOrDefault(text, text);
            int occurrence = 1;
            if (target.endsWith("#2")) {
                target = target.substring(0, target.length() - 2);
                occurrence = 2;
            } else if (!inText.containsKey(text)) {
                occurrence = nth.merge(target, 1, Integer::sum);
                if (target.equals("Install & Run") && occurrence > 2) {
                    occurrence = 1; // the in-text [Install & Run](#install--run) after the two contents entries
                }
            }
            Spot heading = nthHeading(headings, target, occurrence);
            if (heading == null) {
                wrong.add("a link reads '" + text + "', which names no heading");
                continue;
            }
            checked++;
            if (link.targetPage() != heading.page()
                    || link.targetTop() >= 0 && (link.targetTop() < heading.y() || link.targetTop() > heading.y() + 60)) {
                wrong.add("'" + text + "' jumps to page " + link.targetPage() + ", not to its heading on page " + heading.page());
            }
        }
        int expected = HEADINGS.size() + 4;
        if (checked != expected) {
            wrong.add(checked + " links to headings, expected " + expected + " (the contents and four in the text)");
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /**
     * The links that jump inside the document, with the text under them; a link that wraps onto the
     * next line is two boxes with the same target, read as one link.
     */
    private static List<List<Object>> wrappedLinks(FeaturePdf pdf) {
        List<List<Object>> out = new ArrayList<>();
        Link previous = null;
        for (Link link : pdf.links()) {
            if (link.uri() != null) {
                previous = null;
                continue;
            }
            String text = textUnder(pdf, link);
            if (previous != null && previous.page() == link.page() && previous.targetPage() == link.targetPage()
                    && previous.targetTop() == link.targetTop() && link.box().getMaxY() < previous.box().getMinY()
                    && !NOTE_NUMBER.matcher(text).matches()) {
                List<Object> last = out.get(out.size() - 1);
                last.set(1, last.get(1) + " " + text);
            } else {
                out.add(new ArrayList<>(List.of(link, text)));
            }
            previous = link;
        }
        return out;
    }

    private static Spot nthHeading(List<Spot> spots, String text, int occurrence) {
        int seen = 0;
        for (int i = 0; i < HEADINGS.size(); i++) {
            if (HEADINGS.get(i).text().equals(text) || HEADINGS.get(i).firstLine().equals(text)) {
                if (++seen == occurrence) {
                    return spots.get(i);
                }
            }
        }
        return null;
    }

    private static String missingAddresses(List<String> uris) {
        List<String> missing = new ArrayList<>();
        for (String address : ADDRESSES) {
            if (uris.stream().noneMatch(u -> u.equals(address) || address.startsWith("www.") && u.endsWith("//" + address))) {
                missing.add(address);
            }
        }
        return missing.isEmpty() ? null : "not a link, though the Markdown makes it one: " + String.join(", ", missing);
    }

    private static String pdfFootnotes(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        for (int n = 1; n <= 8; n++) {
            String marker = "[" + n + "]";
            List<Link> links = pdf.links().stream().filter(l -> l.uri() == null && textUnder(pdf, l).equals(marker)).toList();
            List<Spot> drawn = pdf.find(marker);
            if (drawn.size() != 2) {
                wrong.add(marker + " is drawn " + drawn.size() + " times");
                continue;
            }
            Spot cite = drawn.get(0);
            Spot note = drawn.get(1);
            boolean forward = links.stream().anyMatch(l -> l.page() == cite.page()
                    && Math.abs(l.box().getCenterY() - cite.y()) < 12 && lands(l, note));
            boolean back = links.stream().anyMatch(l -> l.page() == note.page()
                    && Math.abs(l.box().getCenterY() - note.y()) < 12 && lands(l, cite));
            if (!forward) {
                wrong.add(marker + " does not jump to its note");
            }
            if (!back) {
                wrong.add("note " + marker + " does not jump back to its marker");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /** Whether a link jumps to the page of {@code spot}, to a view whose top is at or just above it. */
    private static boolean lands(Link link, Spot spot) {
        return link.targetPage() == spot.page()
                && (link.targetTop() < 0 || link.targetTop() >= spot.y() && link.targetTop() <= spot.y() + 60);
    }

    /** The colour of the smallest filled shape under the first character of each callout. */
    private static String families(FeaturePdf pdf, String what) {
        Map<String, String> colours = new LinkedHashMap<>();
        for (String text : CALLOUT_FAMILIES.keySet()) {
            FeaturePdf.Fill panel = panelUnder(pdf, text);
            colours.put(text, panel == null ? null : panel.rgb());
        }
        return judgeFamilies(colours, what);
    }

    private static String families(FeatureDocx docx) {
        Map<String, String> colours = new LinkedHashMap<>();
        for (String text : CALLOUT_FAMILIES.keySet()) {
            colours.put(text, docx.accentOf(text));
        }
        return judgeFamilies(colours, "accent");
    }

    private static String judgeFamilies(Map<String, String> colours, String what) {
        List<String> wrong = new ArrayList<>();
        colours.forEach((text, colour) -> {
            if (colour == null) {
                wrong.add("'" + text + "' has no " + what);
            }
        });
        if (!wrong.isEmpty()) {
            return String.join("; ", wrong);
        }
        Map<String, Set<String>> byFamily = new LinkedHashMap<>();
        CALLOUT_FAMILIES.forEach((text, family) ->
                byFamily.computeIfAbsent(family, f -> new LinkedHashSet<>()).add(colours.get(text).toUpperCase()));
        byFamily.forEach((family, set) -> {
            if (set.size() != 1) {
                wrong.add("the " + family + " callouts have " + set.size() + " colours");
            }
        });
        Set<String> distinct = byFamily.values().stream().flatMap(Set::stream).collect(Collectors.toSet());
        if (wrong.isEmpty() && distinct.size() != byFamily.size()) {
            wrong.add(byFamily.size() + " variant families share " + distinct.size() + " colours");
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /** The smallest coloured fill that holds the first character of {@code text}, or {@code null}. */
    private static FeaturePdf.Fill panelUnder(FeaturePdf pdf, String text) {
        Spot spot = pdf.first(text);
        if (spot == null) {
            return null;
        }
        return pdf.fills().stream()
                .filter(f -> f.page() == spot.page() && f.box().contains(spot.x() + 0.5, spot.y() + 1)
                        && !f.rgb().equals("ffffff") && f.box().getWidth() > 20 && f.box().getHeight() > 10)
                .min((a, b) -> Double.compare(a.box().getWidth() * a.box().getHeight(),
                        b.box().getWidth() * b.box().getHeight()))
                .orElse(null);
    }

    private static String nestedBlocks(FeaturePdf pdf) {
        FeaturePdf.Fill outer = panelUnder(pdf, "The outer callout holds");
        FeaturePdf.Fill middle = panelUnder(pdf, "The middle callout has a note.");
        FeaturePdf.Fill inner = panelUnder(pdf, "The innermost callout.");
        if (outer == null || middle == null || inner == null) {
            return "a nested ::: block has no panel";
        }
        List<String> wrong = new ArrayList<>();
        if (!(contains(outer, middle) && contains(middle, inner)) || middle.box().equals(outer.box())
                || inner.box().equals(middle.box())) {
            wrong.add("the nested panels are not drawn one inside the other");
        }
        for (String inside : List.of("Key", "a list item in a callout", "int answer = 42;")) {
            Spot spot = pdf.find(inside).stream().filter(s -> s.page() == outer.page()).findFirst().orElse(null);
            if (spot == null || !outer.box().contains(spot.x() + 0.5, spot.y() + 1)) {
                wrong.add("'" + inside + "' is not drawn inside the outer block");
            }
        }
        Spot above = pdf.first("The outer callout holds");
        Spot below = pdf.find("Key").stream().filter(s -> s.page() == outer.page()).findFirst().orElse(null);
        // The table's top is the top of the smallest fill under its header, the header row's background.
        double tableTop = below == null ? Double.MAX_VALUE : pdf.fills().stream()
                .filter(f -> f.page() == below.page() && f.box().contains(below.x() + 0.5, below.y() + 1)
                        && f.box().getWidth() < outer.box().getWidth())
                .min(Comparator.comparingDouble(f -> f.box().getWidth() * f.box().getHeight()))
                .map(f -> f.box().getMaxY()).orElse(below.y() + below.size());
        boolean rule = above != null && below != null && pdf.strokes().stream().anyMatch(s -> s.page() == outer.page()
                && s.box().getHeight() < 1 && s.box().getWidth() > 100
                && outer.box().contains(s.box().getCenterX(), s.box().getCenterY())
                && s.box().getCenterY() < above.y() && s.box().getCenterY() > tableTop + 2);
        if (!rule) {
            wrong.add("no rule is drawn inside the outer block between its first line and its table");
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static boolean contains(FeaturePdf.Fill outer, FeaturePdf.Fill inner) {
        return outer.page() == inner.page() && outer.box().contains(inner.box().getCenterX(), inner.box().getCenterY())
                && outer.box().getWidth() >= inner.box().getWidth() && outer.box().getHeight() >= inner.box().getHeight();
    }

    private static String pdfAlerts(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        Set<String> colours = new LinkedHashSet<>();
        List<String> titles = List.of("Note", "Tip", "Important", "Warning", "Caution");
        for (int i = 0; i < ALERTS.size(); i++) {
            String body = ALERTS.get(i);
            FeaturePdf.Fill panel = panelUnder(pdf, body);
            if (panel == null) {
                wrong.add("'" + body + "' has no panel");
                continue;
            }
            colours.add(panel.rgb());
            String title = titles.get(i);
            boolean titled = pdf.find(title).stream().anyMatch(s -> s.page() == panel.page()
                    && panel.box().contains(s.x() + 0.5, s.y() + 1));
            if (!titled) {
                wrong.add("the " + title + " alert has no title on its panel");
            }
        }
        if (wrong.isEmpty() && colours.size() != ALERTS.size()) {
            wrong.add("the five alerts share " + colours.size() + " colours");
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String docxAlerts(FeatureDocx docx) {
        Set<String> colours = new LinkedHashSet<>();
        for (String body : ALERTS) {
            String accent = docx.accentOf(body);
            if (accent == null) {
                return "'" + body + "' is not in a panel with an accent";
            }
            colours.add(accent.toUpperCase());
        }
        return colours.size() == ALERTS.size() ? null : "the five alerts share " + colours.size() + " colours";
    }

    private static String nestedTables(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        for (List<String> cells : NESTED_TABLES) {
            if (pdf.find(cells.get(0)).stream().noneMatch(head -> table(pdf, head, cells))) {
                wrong.add("the table with '" + cells.get(0) + "' is not laid out in rows and columns");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /** Whether the four cells, from {@code head}, form a header row and a body row of two columns. */
    private static boolean table(FeaturePdf pdf, Spot head, List<String> cells) {
        Spot head2 = pdf.find(cells.get(1)).stream()
                .filter(s -> s.page() == head.page() && Math.abs(s.y() - head.y()) < 0.5 && s.x() > head.x())
                .findFirst().orElse(null);
        Spot body1 = pdf.find(cells.get(2)).stream()
                .filter(s -> s.page() == head.page() && s.y() < head.y() && head.y() - s.y() < 4 * head.size()
                        && Math.abs(s.x() - head.x()) < 0.5)
                .findFirst().orElse(null);
        Spot body2 = body1 == null || head2 == null ? null : pdf.find(cells.get(3)).stream()
                .filter(s -> s.page() == body1.page() && Math.abs(s.y() - body1.y()) < 0.5 && s.x() > body1.x())
                .findFirst().orElse(null);
        return head2 != null && body1 != null && body2 != null;
    }

    private static String longTable(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        Map<Integer, Double> firstRowTop = new LinkedHashMap<>();
        int previousPage = 0;
        double previousY = Double.MAX_VALUE;
        for (int n = 1; n <= LONG_TABLE_ROWS; n++) {
            List<Spot> rows = pdf.find("Row " + n + " of the long table");
            if (rows.size() != 1) {
                wrong.add("row " + n + " is drawn " + rows.size() + " times");
                continue;
            }
            Spot row = rows.get(0);
            if (row.page() < previousPage || row.page() == previousPage && row.y() >= previousY) {
                wrong.add("row " + n + " is out of order");
            }
            previousPage = row.page();
            previousY = row.y();
            firstRowTop.putIfAbsent(row.page(), row.y());
        }
        if (firstRowTop.size() < 2) {
            wrong.add("the long table is on " + firstRowTop.size() + " page");
        }
        for (Map.Entry<Integer, Double> page : firstRowTop.entrySet()) {
            boolean header = pdf.find("Long quoted table").stream()
                    .anyMatch(s -> s.page() == page.getKey() && s.y() > page.getValue());
            if (!header) {
                wrong.add("no header row above the rows on page " + page.getKey());
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String headingsKept(FeaturePdf pdf) {
        List<FeaturePdf.Line> lines = pdf.lines();
        List<String> wrong = new ArrayList<>();
        List<Spot> headings = headingSpots(pdf);
        for (int i = 0; i < HEADINGS.size(); i++) {
            Spot heading = headings.get(i);
            if (heading == null) {
                continue;
            }
            double lowest = lines.stream().filter(l -> l.page() == heading.page()).mapToDouble(FeaturePdf.Line::y)
                    .min().orElse(heading.y());
            boolean last = Math.abs(lowest - heading.y()) < 0.5
                    || HEADINGS.get(i).text().contains(" and its second line") && heading.y() - lowest < 20;
            if (last) {
                wrong.add("'" + HEADINGS.get(i).text() + "' ends page " + heading.page());
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /** The recorded first page of each numbered section, per theme, in section-pages.txt. */
    private static String sectionPages(FeaturePdf pdf) {
        String theme = pdf.theme();
        Map<String, Integer> expected = new LinkedHashMap<>();
        for (String entry : FeatureSource.entries("section-pages.txt")) {
            String[] parts = entry.split("\\|");
            if (parts[0].strip().equals(theme)) {
                expected.put(parts[1].strip(), Integer.parseInt(parts[2].strip()));
            }
        }
        if (expected.isEmpty()) {
            return "section-pages.txt has no pages for the " + theme + " theme";
        }
        List<Spot> headings = headingSpots(pdf);
        List<String> moved = new ArrayList<>();
        int pages = 0;
        for (int i = 0; i < HEADINGS.size(); i++) {
            Heading heading = HEADINGS.get(i);
            Integer page = expected.get(heading.text());
            if (page != null) {
                pages++;
                int actual = headings.get(i) == null ? 0 : headings.get(i).page();
                if (actual != page) {
                    moved.add("'" + heading.text() + "' starts on page " + actual + ", recorded " + page);
                }
            }
        }
        if (pages != expected.size() - 1) {
            moved.add("section-pages.txt names a heading the document does not have");
        }
        if (!expected.containsKey("pages") || expected.get("pages") != pdf.pages()) {
            moved.add("the document has " + pdf.pages() + " pages, recorded " + expected.get("pages"));
        }
        return moved.isEmpty() ? null : String.join("; ", moved);
    }

    private static String hardBreaks(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        for (List<String> pair : HARD_BREAKS) {
            Spot first = pdf.find(pair.get(0)).stream().reduce((a, b) -> b).orElse(null);
            if (first == null) {
                wrong.add("'" + pair.get(0) + "' is not drawn");
                continue;
            }
            Spot second = pdf.find(pair.get(1)).stream()
                    .filter(s -> s.page() > first.page() || s.page() == first.page() && s.y() < first.y())
                    .findFirst().orElse(null);
            FeaturePdf.Line line = pdf.lines().stream().filter(l -> l.page() == first.page()
                    && Math.abs(l.y() - first.y()) < 0.5 && l.text().contains(pair.get(0))).findFirst().orElse(null);
            boolean sameLine = line != null && line.text().contains(pair.get(0) + pair.get(1))
                    || line != null && line.text().contains(pair.get(0) + " " + pair.get(1));
            if (second == null || sameLine || second.page() == first.page() && first.y() - second.y() > 3 * first.size()) {
                wrong.add("'" + pair.get(1) + "' does not start the line after '" + pair.get(0) + "'");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /** The pixel size of each fixture picture, by its name. */
    private static Map<String, String> fixtureSizes() {
        Map<String, String> out = new LinkedHashMap<>();
        for (String name : List.of("square", "tiny")) {
            try {
                BufferedImage image = ImageIO.read(FeatureSource.file("images/" + name + ".png").toFile());
                out.put(name, image.getWidth() + "x" + image.getHeight());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return out;
    }

    private static Map<String, Integer> countPdfImages(FeaturePdf pdf) {
        Map<String, Integer> out = new LinkedHashMap<>();
        fixtureSizes().forEach((name, size) -> out.put(name, (int) pdf.images().stream()
                .filter(i -> (i.pixelWidth() + "x" + i.pixelHeight()).equals(size)).count()));
        return out;
    }

    private static Map<String, Integer> countDocxImages(FeatureDocx docx) throws IOException {
        Map<String, String> sizes = fixtureSizes();
        Map<String, Integer> out = new LinkedHashMap<>();
        sizes.keySet().forEach(name -> out.put(name, 0));
        for (Paragraph paragraph : docx.paragraphs()) {
            for (String id : paragraph.pictures()) {
                String size = docx.pictureSize(id);
                sizes.forEach((name, fixture) -> {
                    if (fixture.equals(size)) {
                        out.merge(name, 1, Integer::sum);
                    }
                });
            }
        }
        return out;
    }

    private static String pictures(Map<String, Integer> counts) {
        Map<String, Integer> expected = Map.of("square", 3, "tiny", 2);
        return counts.equals(expected) ? null : "pictures drawn: " + new java.util.TreeMap<>(counts) + ", expected "
                + new java.util.TreeMap<>(expected);
    }

    private static final List<String> DONE_TASKS = List.of("A done task with", "A nested done task");
    private static final List<String> OPEN_TASKS = List.of("An open task", "A nested open task with", "A third-level task");

    private static String taskBoxes(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        for (String task : concat(DONE_TASKS, OPEN_TASKS)) {
            Spot text = pdf.first(task);
            if (text == null) {
                wrong.add("'" + task + "' is not drawn");
                continue;
            }
            FeaturePdf.Stroke box = pdf.strokes().stream().filter(s -> s.page() == text.page()
                    && Math.abs(s.box().getWidth() - s.box().getHeight()) < 1 && s.box().getWidth() > 4
                    && s.box().getMaxX() <= text.x() && text.x() - s.box().getMaxX() < 12
                    && s.box().getMinY() <= text.y() + 2 && s.box().getMaxY() >= text.y()).findFirst().orElse(null);
            if (box == null) {
                wrong.add("'" + task + "' has no box");
                continue;
            }
            boolean marked = pdf.fills().stream().anyMatch(f -> f.page() == text.page()
                    && box.box().contains(f.box().getCenterX(), f.box().getCenterY()));
            if (marked != DONE_TASKS.contains(task)) {
                wrong.add("'" + task + "' is " + (marked ? "" : "not ") + "marked");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String docxTaskBoxes(FeatureDocx docx) {
        Set<String> done = new TreeSet<>();
        Set<String> open = new TreeSet<>();
        for (String task : concat(DONE_TASKS, OPEN_TASKS)) {
            Paragraph p = paragraph(docx, task);
            if (p == null || p.pictures().size() != 1) {
                return "'" + task + "' has " + (p == null ? "no paragraph" : p.pictures().size() + " pictures");
            }
            (DONE_TASKS.contains(task) ? done : open).add(docx.relationship(p.pictures().get(0)));
        }
        return done.size() == 1 && open.size() == 1 && !done.equals(open) ? null
                : "done tasks use " + done.size() + " picture(s), open tasks " + open.size() + ", shared " + !java.util.Collections.disjoint(done, open);
    }

    private static String lists(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        for (String[] item : new String[][]{{"7.", "Item seven"}, {"8.", "Item eight"}, {"9.", "Item nine"}}) {
            FeaturePdf.Line line = pdf.line(item[1]);
            if (line == null || !line.text().strip().startsWith(item[0])) {
                wrong.add("'" + item[1] + "' is not numbered " + item[0]);
            }
        }
        String[][] nested = {{"Item eight", "a nested bullet"}, {"a nested bullet", "a deeper bullet"},
                {"A done task with", "A nested done task"}, {"A nested open task with", "A third-level task"}};
        for (String[] pair : nested) {
            Spot parent = pdf.first(pair[0]);
            Spot child = pdf.first(pair[1]);
            if (parent == null || child == null || child.x() <= parent.x()) {
                wrong.add("'" + pair[1] + "' does not start right of '" + pair[0] + "'");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String code(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        Spot def = pdf.first("def greet(name):");
        Spot comment = pdf.first("# a comment");
        Spot kotlin = pdf.first("fun main()");
        if (def == null || comment == null || kotlin == null) {
            return "a code line is not drawn";
        }
        if (!(comment.y() < def.y() && comment.x() > def.x() + 2 * def.size())) {
            wrong.add("the tilde-fenced code loses its line or its leading spaces");
        }
        for (Spot spot : List.of(def, comment, kotlin)) {
            String font = spot.font().toLowerCase();
            if (!(font.contains("courier") || font.contains("mono"))) {
                wrong.add("code is drawn in " + spot.font());
                break;
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String rules(FeaturePdf pdf) {
        Spot above = pdf.first("A quote above a rule.");
        Spot below = pdf.first("A quote below the rule.");
        if (above == null || below == null) {
            return "the quote around the rule is not drawn";
        }
        boolean rule = pdf.strokes().stream().anyMatch(s -> s.page() == above.page() && s.box().getHeight() < 1
                && s.box().getWidth() > 50 && s.box().getCenterY() < above.y() && s.box().getCenterY() > below.y())
                || pdf.fills().stream().anyMatch(f -> f.page() == above.page() && f.box().getHeight() < 2
                && f.box().getWidth() > 50 && f.box().getCenterY() < above.y() && f.box().getCenterY() > below.y());
        return rule ? null : "no rule is drawn between the two lines of the quote";
    }

    private static String frontMatter(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        Spot contents = pdf.find("1. Links and Anchors").stream().findFirst().orElse(null);
        for (String field : List.of("Feature Benchmark", "What the rendering benchmark leaves out",
                "GraphCompose Markdown", "2026-12-30")) {
            Spot spot = pdf.first(field);
            if (spot == null || contents == null || spot.page() != 1 || spot.y() <= contents.y()) {
                wrong.add("'" + field + "' is not drawn above the contents");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /** A script of the mixed-script section, with the characters of its letters. */
    enum Script {
        CYRILLIC("cyrillic", "Cyrillic", "Кириллица Привет"),
        GREEK("greek", "Greek", "Ελληνικά αβγ δέλτα"),
        ARABIC("arabic", "Arabic", "العربية مرحبا"),
        JAPANESE("japanese", "Japanese", "日本語");

        final String id;
        final String name;
        final String letters;

        Script(String id, String name, String letters) {
            this.id = id;
            this.name = name;
            this.letters = letters;
        }
    }

    /** The letters of a script that no painted, unreplaced glyph shows. */
    private static String notDrawn(FeaturePdf pdf, Script script) {
        Set<Integer> drawn = new TreeSet<>();
        List<Glyph> section = pdf.between("Latin, ", "13. Punctuation");
        if (section == null) {
            return "the mixed-script section is not drawn";
        }
        for (Glyph glyph : section) {
            if (!glyph.replaced()) {
                glyph.text().codePoints().forEach(drawn::add);
            }
        }
        Set<Integer> missing = new TreeSet<>();
        script.letters.codePoints().filter(Character::isLetter).filter(c -> !drawn.contains(c)).forEach(missing::add);
        return missing.isEmpty() ? null : script.name + " letters are drawn as '?' in the " + pdf.theme()
                + " theme instead of their glyphs: " + missing.stream()
                .map(c -> String.format("U+%04X", c)).collect(Collectors.joining(" "));
    }

    private static String shortcodes(FeaturePdf pdf) {
        String painted = pdf.lines().stream().map(FeaturePdf.Line::text).collect(Collectors.joining("\n"));
        List<String> wrong = new ArrayList<>();
        for (String code : List.of(":rocket:", ":white_check_mark:", ":heart:", ":star:")) {
            if (painted.contains(code)) {
                wrong.add(code + " is drawn as text");
            }
        }
        if (emojiMarks(pdf, "Shortcodes:", "and an unknown") < 3) {
            wrong.add("the three shortcode emoji are not drawn");
        }
        if (!painted.contains(":definitelynotanemoji:")) {
            wrong.add("the unknown :definitelynotanemoji: is not drawn as text");
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String typedEmoji(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        String typed = replaced(pdf, "Typed", "Not");
        if (typed != null) {
            wrong.add("typed emoji: " + typed);
        }
        if (emojiMarks(pdf, "Typed", "Not in the set") < 3) {
            wrong.add("the three typed emoji are not drawn");
        }
        String geometric = replaced(pdf, "Geometric", "Status");
        if (geometric != null) {
            wrong.add("geometric emoji: " + geometric);
        }
        long line = marksRightOf(pdf, pdf.first("Geometric shapes:"));
        if (line < 9) {
            wrong.add(line + " geometric emoji drawn in the text line, expected 9");
        }
        Spot blocker = pdf.find("blocker").stream().reduce((a, b) -> b).orElse(null);
        Spot done = blocker == null ? null : pdf.find("done").stream()
                .filter(d -> d.page() > blocker.page() || d.page() == blocker.page() && d.y() < blocker.y())
                .findFirst().orElse(null); // the next row, which may start the next page
        for (Spot cell : java.util.Arrays.asList(blocker, done)) {
            if (marksRightOf(pdf, cell) < 1) {
                wrong.add("a geometric emoji in the table is not drawn");
                break;
            }
        }
        String code = replaced(pdf, "Priority:", "nice");
        if (code != null) {
            wrong.add("geometric emoji in code: " + code);
        }
        // A shape stands in for each geometric emoji: a filled mark in the code line and table cells.
        Spot priority = pdf.first("Priority:");
        long shapes = priority == null ? 0 : pdf.fills().stream().filter(f -> f.page() == priority.page()
                && Math.abs(f.box().getCenterY() - priority.y() - priority.size() * 0.3) < priority.size()
                && f.box().getWidth() < 2 * priority.size() && f.box().getMinX() > priority.x()).count();
        if (shapes < 3) {
            wrong.add(shapes + " geometric shapes in the code line, expected 3");
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /**
     * How many filled shapes or images are drawn on the line of {@code before}, left of it and right of
     * {@code after} when that is on the same line (else from the line's start): the vector emoji.
     */
    private static long emojiMarks(FeaturePdf pdf, String after, String before) {
        Spot end = pdf.first(before);
        Spot start = pdf.first(after);
        if (end == null || start == null) {
            return 0;
        }
        double from = start.page() == end.page() && Math.abs(start.y() - end.y()) < 0.5 ? start.x() : 0;
        long fills = pdf.fills().stream().filter(f -> f.page() == end.page() && f.box().getCenterX() > from
                && f.box().getCenterX() < end.x() && Math.abs(f.box().getCenterY() - end.y() - 0.3 * end.size()) < end.size())
                .map(f -> Math.round(f.box().getCenterX() / end.size())).distinct().count();
        long images = pdf.images().stream().filter(i -> i.page() == end.page() && i.box().getCenterX() > from
                && i.box().getCenterX() < end.x() && Math.abs(i.box().getCenterY() - end.y() - 0.3 * end.size()) < end.size())
                .count();
        return fills + images;
    }

    /** How many emoji-sized filled shapes or images are drawn on the line of {@code spot}, right of it. */
    private static long marksRightOf(FeaturePdf pdf, Spot spot) {
        if (spot == null) {
            return 0;
        }
        long fills = pdf.fills().stream().filter(f -> f.page() == spot.page() && f.box().getMinX() > spot.x()
                && f.box().getWidth() < 2 * spot.size()
                && Math.abs(f.box().getCenterY() - spot.y() - 0.3 * spot.size()) < spot.size())
                .map(f -> Math.round(f.box().getCenterX() / spot.size())).distinct().count();
        long images = pdf.images().stream().filter(i -> i.page() == spot.page() && i.box().getMinX() > spot.x()
                && Math.abs(i.box().getCenterY() - spot.y() - 0.3 * spot.size()) < spot.size()).count();
        return fills + images;
    }

    /** How many characters between two painted texts are drawn as '?' or the missing-glyph box. */
    private static String replaced(FeaturePdf pdf, String from, String to) {
        List<Glyph> span = pdf.between(from, to);
        if (span == null) {
            return "'" + from + "' … '" + to + "' is not drawn";
        }
        long count = span.stream().filter(Glyph::replaced).count();
        return count == 0 ? null : count + " characters are drawn as '?' instead of emoji";
    }

    private static String footer(FeaturePdf pdf) {
        List<String> wrong = new ArrayList<>();
        for (int page = 1; page <= pdf.pages(); page++) {
            String expected = "Page " + page + " of " + pdf.pages();
            int at = page;
            if (pdf.find(expected).stream().noneMatch(s -> s.page() == at)) {
                wrong.add("page " + page + " has no '" + expected + "'");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String smartPunctuation(String text) {
        String line = normalize(text);
        List<String> wrong = new ArrayList<>();
        for (String expected : List.of("\u201CStraight quotes\u201D", "\u2013 a dash \u2014", "an ellipsis\u2026",
                "don\u2019t change", "--flag \"x\"")) {
            if (!line.contains(expected)) {
                wrong.add("no '" + expected + "'");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String docxHeadings(FeatureDocx docx) {
        List<String> actual = new ArrayList<>();
        List<String> wrong = new ArrayList<>();
        Set<String> bookmarks = new LinkedHashSet<>();
        for (Paragraph p : docx.paragraphs()) {
            Matcher level = Pattern.compile("Heading(\\d)").matcher(p.style());
            if (level.matches()) {
                actual.add(level.group(1) + " " + p.text().replace('\n', ' '));
                if (!p.keepNext()) {
                    wrong.add("'" + p.text() + "' is not kept with the next paragraph");
                }
                if (p.bookmarks().isEmpty() || !bookmarks.add(p.bookmarks().get(0))) {
                    wrong.add("'" + p.text() + "' has no bookmark of its own");
                }
            }
        }
        List<String> expected = HEADINGS.stream().map(h -> h.level() + " " + h.text()).toList();
        if (!expected.equals(actual)) {
            wrong.add(0, "the Word headings are " + actual);
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static List<String> headingBookmarks(FeatureDocx docx) {
        return docx.paragraphs().stream().filter(p -> p.style().startsWith("Heading"))
                .map(p -> p.bookmarks().isEmpty() ? "" : p.bookmarks().get(0)).toList();
    }

    private static String docxHeadingLinks(FeatureDocx docx) {
        List<String> bookmarks = headingBookmarks(docx);
        if (bookmarks.size() != HEADINGS.size()) {
            return "the DOCX has " + bookmarks.size() + " headings";
        }
        List<String> wrong = new ArrayList<>();
        // The contents: one paragraph per heading, in order, each linking to that heading.
        List<Paragraph> contents = docx.paragraphs().stream()
                .filter(p -> p.style().isEmpty() && p.anchors().size() == 1 && p.bookmarks().isEmpty()
                        && HEADINGS.stream().anyMatch(h -> h.text().equals(p.text())))
                .toList();
        if (contents.size() != HEADINGS.size()) {
            wrong.add("the contents have " + contents.size() + " entries");
        } else {
            for (int i = 0; i < HEADINGS.size(); i++) {
                if (!contents.get(i).anchors().get(0).equals(bookmarks.get(i))) {
                    wrong.add("the contents entry '" + HEADINGS.get(i).text() + "' points at another heading");
                }
            }
        }
        Paragraph jump = paragraph(docx, "Jump to Install & Run");
        List<String> expected = List.of(bookmarks.get(2), bookmarks.get(3), bookmarks.get(7), bookmarks.get(4));
        if (jump == null || !jump.anchors().equals(expected)) {
            wrong.add("the links in 'Jump to …' point at " + (jump == null ? "nothing" : jump.anchors())
                    + ", their headings' bookmarks are " + expected);
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String docxFootnotes(FeatureDocx docx) {
        Map<String, Paragraph> byBookmark = new LinkedHashMap<>();
        docx.paragraphs().forEach(p -> p.bookmarks().forEach(b -> byBookmark.putIfAbsent(b, p)));
        List<String> wrong = new ArrayList<>();
        int markers = 0;
        int notes = 0;
        for (Paragraph p : docx.paragraphs()) {
            Matcher note = NOTE_NUMBER.matcher(p.text());
            boolean isNote = note.lookingAt();
            List<String> numbers = new ArrayList<>();
            Matcher all = NOTE_NUMBER.matcher(p.text());
            while (all.find()) {
                numbers.add(all.group());
            }
            List<String> anchors = p.anchors().stream().filter(a -> a.startsWith("fn")).toList();
            for (int i = 0; i < anchors.size(); i++) {
                String anchor = anchors.get(i);
                String number = isNote ? note.group() : i < numbers.size() ? numbers.get(i) : "?";
                Paragraph target = byBookmark.get(anchor);
                if (isNote) {
                    notes++;
                } else {
                    markers++;
                }
                if (target == null) {
                    wrong.add((isNote ? "note " + number + " links back to " : "marker " + number + " links to ") + anchor
                            + ", which no paragraph has");
                } else if (isNote ? !target.text().contains(number) || NOTE_NUMBER.matcher(target.text()).lookingAt()
                        : !target.text().startsWith(number)) {
                    wrong.add((isNote ? "note " : "marker ") + number + " links to the wrong paragraph");
                }
            }
        }
        if (markers != 8 || notes != 8) {
            wrong.add(markers + " markers and " + notes + " notes have links, expected 8 and 8");
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String docxLongTable(FeatureDocx docx) {
        List<List<Row>> pieces = docx.tables().stream()
                .filter(t -> !t.isEmpty() && t.stream().anyMatch(r -> r.text().contains("of the long table")))
                .filter(t -> t.stream().allMatch(r -> r.text().split("of the long table", -1).length <= 2))
                .toList();
        List<String> wrong = new ArrayList<>();
        List<Integer> numbers = new ArrayList<>();
        for (List<Row> piece : pieces) {
            if (!piece.get(0).header() || !piece.get(0).text().contains("Long quoted table")) {
                wrong.add("a piece of the long table does not start with the repeating header row");
            }
            for (Row row : piece.subList(1, piece.size())) {
                Matcher m = Pattern.compile("Row (\\d+) of the long table").matcher(row.text());
                if (m.find()) {
                    numbers.add(Integer.parseInt(m.group(1)));
                }
            }
        }
        List<Integer> expected = new ArrayList<>();
        for (int n = 1; n <= LONG_TABLE_ROWS; n++) {
            expected.add(n);
        }
        if (pieces.isEmpty() || !numbers.equals(expected)) {
            wrong.add("the long table's rows are " + (numbers.size() == LONG_TABLE_ROWS ? "out of order" : numbers.size() + " rows"));
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    private static String docxHardBreaks(FeatureDocx docx) {
        List<String> wrong = new ArrayList<>();
        for (List<String> pair : HARD_BREAKS) {
            Paragraph p = paragraph(docx, pair.get(0));
            if (p == null || p.breaks() < 1 || !p.text().contains(pair.get(0) + "\n" + pair.get(1))) {
                wrong.add("'" + pair.get(0) + "' is not followed by a line break and '" + pair.get(1) + "'");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /** The last paragraph whose text contains {@code text} (the body comes after the contents). */
    private static Paragraph paragraph(FeatureDocx docx, String text) {
        Paragraph found = null;
        for (Paragraph p : docx.paragraphs()) {
            if (p.text().contains(text)) {
                found = p;
            }
        }
        return found;
    }

    private static List<String> concat(List<String> a, List<String> b) {
        List<String> out = new ArrayList<>(a);
        out.addAll(b);
        return out;
    }
}
