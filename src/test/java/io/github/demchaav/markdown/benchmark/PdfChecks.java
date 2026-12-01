package io.github.demchaav.markdown.benchmark;

import com.demcha.compose.document.style.DocumentInsets;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Observer;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Reads;
import io.github.demchaav.markdown.benchmark.PdfInk.Fill;
import io.github.demchaav.markdown.benchmark.PdfInk.Glyph;
import io.github.demchaav.markdown.benchmark.PdfInk.Image;
import io.github.demchaav.markdown.benchmark.PdfInk.Link;
import io.github.demchaav.markdown.benchmark.PdfInk.Mark;
import io.github.demchaav.markdown.benchmark.PdfInk.Stroke;

import java.awt.geom.Rectangle2D;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static io.github.demchaav.markdown.benchmark.BenchmarkRenders.WHOLE;

/**
 * The PDF checks. They read drawing commands, extracted text, links and the outline. They do not
 * compare images, and they prove neither the shaping nor the order of Arabic text.
 */
final class PdfChecks {

    static final String CYRILLIC = "Українська: Генерація документів та форматування тексту."
            + "Русский: Создание и редактирование документов.";
    static final String JAPANESE = "日本語: ドキュメントの生成と編集。";
    static final String ARABIC = "إنشاء المستندات وتنسيق النصوص";
    static final String SIGNS = "≤≥≠→←";
    static final List<String> EMOJI = List.of("🚀", "✅", "⚠️", "📄", "💻");
    private static final List<String> EMOJI_IDS =
            List.of("rocket", "check-mark", "warning-sign", "page", "laptop");

    private static final String LONG_IDENTIFIER =
            "very_long_identifier_without_any_natural_breakpoints_1234567890";
    private static final String LONG_CELL = "This is a deliberately long description that should wrap naturally "
            + "inside the table cell without overlapping neighbouring columns or extending beyond the page boundary.";
    private static final String TABLE_8_HEADER = "ID Component Module Status Description";
    private static final int[] EVERYTHING = {WHOLE, 0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10};

    private final BenchmarkRenders renders;
    private final List<BenchmarkCheck> checks = new ArrayList<>();

    private PdfChecks(BenchmarkRenders renders) {
        this.renders = renders;
    }

    static List<BenchmarkCheck> run(BenchmarkRenders renders) {
        PdfChecks checks = new PdfChecks(renders);
        checks.document();
        checks.characters();
        checks.text();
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

    private void on(String id, Reads reads, String requirement, Observer<PdfInk> observer, int... numbers) {
        check(id, reads, requirement).on(renders.pdf(numbers), observer);
    }

    // ---- the document as a whole ----

    private void document() {
        check("pdf.renders", Reads.RENDER, "a part without a table in a list renders")
                .rendered(renders.pdf(0, 1, 2, 3, 4, 5, 6, 7, 8, 10));
        check("pdf.renders-table-in-list", Reads.RENDER, "a document with a table in a list renders")
                .rendered(renders.pdf(WHOLE, 9));
        BenchmarkCheck drawn = check("pdf.text-drawn", Reads.DRAWN_CHARACTERS, "all expected text is drawn in order");
        BenchmarkCheck extracted = check("pdf.text-extracted", Reads.EXTRACTED_TEXT,
                "all expected text can be extracted in order");
        BenchmarkCheck outline = check("pdf.outline", Reads.STRUCTURE, "the outline holds every heading, nested");
        BenchmarkCheck next = check("pdf.heading-before-content", Reads.PAGES,
                "no heading is the last thing on its page");
        for (int number : EVERYTHING) {
            List<String> text = BenchmarkSource.expectedText(number);
            List<BenchmarkSource.Heading> headings = BenchmarkSource.headings(renders.source(number));
            drawn.on(renders.pdf(number), ink -> missing(text, ink.drawnText()));
            extracted.on(renders.pdf(number), ink -> missing(text, ink.extractedText()));
            outline.on(renders.pdf(number), ink -> outline(ink, headings));
            next.on(renders.pdf(number), ink -> headingsBeforeContent(ink, headings));
        }
        on("pdf.pages", Reads.PAGES, "every page is A4 and has text or an image", PdfChecks::pages, EVERYTHING);
        on("pdf.inside-margins", Reads.POSITIONS, "nothing is drawn outside the page margins",
                ink -> insideMargins(ink, renders.theme().tokens().page().margin()), EVERYTHING);
        on("pdf.text-not-covered", Reads.POSITIONS,
                "no background covers text; the identifier in row 004 has its own check",
                PdfChecks::textNotCovered, EVERYTHING);
        on("pdf.links", Reads.STRUCTURE, "links have the right text and address",
                ink -> links(ink, List.of("documentation -> https://example.com/docs")), 2);
        check("pdf.links-in-tables", Reads.STRUCTURE, "links in tables have the right text and address")
                .on(renders.pdf(5), ink -> links(ink, List.of("Readmore -> https://example.com")));
        check("pdf.links-in-text", Reads.STRUCTURE, "text links and autolinks have the right text and address")
                .on(renders.pdf(6), ink -> links(ink, TEXT_LINKS));
        check("pdf.links-in-whole-document", Reads.STRUCTURE, "every link has the right text and address")
                .on(renders.pdf(WHOLE), ink -> links(ink, allLinks()));
    }

    private static final List<String> TEXT_LINKS = List.of(
            "GraphComposerepository -> https://github.com/DemchaAV/GraphCompose",
            "https://example.com -> https://example.com",
            "developer@example.com -> mailto:developer@example.com",
            "CommonMarkspecification -> https://spec.commonmark.org/");

    static List<String> allLinks() {
        List<String> out = new ArrayList<>();
        out.add("documentation -> https://example.com/docs");
        out.add("Readmore -> https://example.com");
        out.addAll(TEXT_LINKS);
        return out;
    }

    private static String missing(List<String> expected, String actual) {
        List<String> missing = BenchmarkSource.missing(expected, actual);
        return missing.isEmpty() ? null : "missing or out of order: " + String.join(" | ", missing);
    }

    private static String outline(PdfInk ink, List<BenchmarkSource.Heading> headings) {
        List<String> expected = new ArrayList<>();
        List<Integer> open = new ArrayList<>();
        for (BenchmarkSource.Heading heading : headings) {
            while (!open.isEmpty() && open.get(open.size() - 1) >= heading.level()) {
                open.remove(open.size() - 1);
            }
            expected.add(open.size() + " " + heading.text());
            open.add(heading.level());
        }
        List<String> actual = ink.outline().stream().map(b -> b.depth() + " " + b.title()).toList();
        return actual.equals(expected) ? null : "expected the outline " + expected + " but it is " + actual;
    }

    static String headingsBeforeContent(PdfInk ink, List<BenchmarkSource.Heading> headings) {
        List<Glyph> found = new ArrayList<>();
        List<Glyph> previous = null;
        for (BenchmarkSource.Heading heading : headings) {
            List<Glyph> glyphs = previous == null ? ink.find(heading.text()) : ink.findAfter(previous, heading.text());
            if (glyphs == null) {
                return "the heading is not drawn: " + heading.text();
            }
            previous = glyphs;
            Glyph last = glyphs.get(glyphs.size() - 1);
            boolean content = ink.marks().stream().anyMatch(m -> m.page() == last.page() && m.order() > last.order()
                    && (m instanceof Glyph || m instanceof Image) && bottom(m) < last.baseline() - 1);
            if (!content) {
                found.add(last);
            }
        }
        return found.isEmpty() ? null : found.size() + " headings have nothing below them on their page";
    }

    private static double bottom(Mark mark) {
        return mark instanceof Glyph glyph ? glyph.baseline() : mark.bounds().getMinY();
    }

    static String pages(PdfInk ink) {
        for (int page = 0; page < ink.pages().size(); page++) {
            int current = page;
            if (Math.abs(ink.pages().get(page).width() - 595.28) > 0.1
                    || Math.abs(ink.pages().get(page).height() - 841.89) > 0.1) {
                return "a page is not A4";
            }
            if (ink.glyphs().stream().noneMatch(g -> g.page() == current)
                    && ink.marks().stream().noneMatch(m -> m.page() == current && m instanceof Image)) {
                return "a page is blank";
            }
        }
        return ink.pages().isEmpty() ? "there are no pages" : null;
    }

    /** A line may reach half its width over the margin, so one point is allowed. */
    static String insideMargins(PdfInk ink, DocumentInsets margin) {
        for (Mark mark : ink.marks()) {
            PdfInk.Page page = ink.pages().get(mark.page());
            Rectangle2D b = mark.bounds();
            if (mark instanceof Glyph glyph && BenchmarkSource.compact(glyph.text()).isEmpty()) {
                continue;
            }
            if (b.getMinX() < margin.left() - 1 || b.getMaxX() > page.width() - margin.right() + 1
                    || b.getMinY() < margin.bottom() - 1 || b.getMaxY() > page.height() - margin.top() + 1) {
                return "outside the margins: " + (mark instanceof Glyph glyph
                        ? "the text " + PdfInk.text(ink.line(glyph))
                        : "a " + mark.getClass().getSimpleName().toLowerCase(Locale.ROOT));
            }
        }
        return null;
    }

    static String textNotCovered(PdfInk ink) {
        Set<Integer> elsewhere = new HashSet<>();
        for (List<Glyph> id = ink.find(LONG_IDENTIFIER); id != null; id = ink.findAfter(id, LONG_IDENTIFIER)) {
            id.forEach(g -> elsewhere.add(g.order()));
        }
        List<Glyph> covered = covered(ink, ink.glyphs()).stream()
                .filter(g -> !elsewhere.contains(g.order())).toList();
        return covered.isEmpty() ? null : "a background covers text: " + PdfInk.text(covered);
    }

    /** Glyphs under a later opaque fill. Thin fills are lines through or under text. */
    private static List<Glyph> covered(PdfInk ink, List<Glyph> glyphs) {
        List<Fill> fills = ink.marks().stream()
                .filter(m -> m instanceof Fill).map(m -> (Fill) m)
                .filter(f -> f.opaque() && f.bounds().getHeight() > 2).toList();
        return glyphs.stream().filter(g -> fills.stream().anyMatch(f -> f.page() == g.page()
                && f.order() > g.order() && overlap(f.bounds(), g.bounds()))).toList();
    }

    private static boolean overlap(Rectangle2D a, Rectangle2D b) {
        Rectangle2D common = a.createIntersection(b);
        return common.getWidth() > 0.2 && common.getHeight() > 0.2;
    }

    private static String links(PdfInk ink, List<String> expected) {
        List<String> actual = new ArrayList<>();
        String uri = null;
        StringBuilder text = new StringBuilder();
        List<Link> links = new ArrayList<>(ink.links().stream().filter(l -> l.uri() != null).toList());
        links.sort(Comparator.comparingInt(Link::page)
                .thenComparing(l -> -Math.round(l.area().getCenterY()))
                .thenComparing(l -> l.area().getMinX()));
        for (Link link : links) {
            if (uri != null && !uri.equals(link.uri())) {
                actual.add(text + " -> " + uri);
                text.setLength(0);
            }
            uri = link.uri();
            text.append(PdfInk.text(under(ink, link)));
        }
        if (uri != null) {
            actual.add(text + " -> " + uri);
        }
        return actual.equals(expected) ? null : "expected the links " + expected + " but they are " + actual;
    }

    private static List<Glyph> under(PdfInk ink, Link link) {
        return ink.glyphs().stream().filter(g -> g.page() == link.page()
                && link.area().contains(g.x() + g.width() / 2, g.baseline() + g.size() * 0.2)).toList();
    }

    // ---- characters that the default fonts may not have ----

    private void characters() {
        glyphs("pdf.cyrillic", CYRILLIC, ink -> ink.between("Document generation engine.", "Deutsch:"), 1);
        glyphs("pdf.hryvnia-sign", "₴", ink -> ink.between("€99.99,", "500"), 1);
        glyphs("pdf.comparison-signs-and-arrows", SIGNS, ink -> ink.between("© ® ™ ±", "Punctuation:"), 1);
        glyphs("pdf.japanese", JAPANESE, ink -> ink.between("Größenänderung.", "Emoji:"), 1);
        glyphs("pdf.arabic", ARABIC, ink -> ink.between("Größenänderung.", "Emoji:"), 1);
        for (int i = 0; i < EMOJI.size(); i++) {
            int slot = i;
            on("pdf.emoji-" + EMOJI_IDS.get(i), Reads.DRAWN_CHARACTERS,
                    "the emoji is drawn as a character, shape or image", ink -> emoji(ink, slot), WHOLE, 1);
        }
        on("pdf.emoji-check-mark-in-table", Reads.DRAWN_CHARACTERS,
                "the emoji in the table is drawn as a character, shape or image",
                PdfChecks::emojiInTable, WHOLE, 5);
        on("pdf.other-characters", Reads.DRAWN_CHARACTERS, "no other character is replaced",
                PdfChecks::otherReplacedCharacters, EVERYTHING);
    }

    private void glyphs(String id, String expected, java.util.function.Function<PdfInk, List<Glyph>> region,
                        int part) {
        on(id, Reads.DRAWN_CHARACTERS, "every character is drawn; shaping and order are not checked", ink -> {
            List<Glyph> drawn = region.apply(ink);
            return drawn == null ? "the text around it is not drawn" : notDrawn(expected, drawn);
        }, WHOLE, part);
    }

    /** Counts characters after normalisation, so that joined Arabic forms and any order are accepted. */
    static String notDrawn(String expected, List<Glyph> glyphs) {
        Map<Integer, Integer> drawn = new HashMap<>();
        for (Glyph glyph : glyphs) {
            if (!glyph.noGlyph()) {
                normalised(glyph.text()).forEach(c -> drawn.merge(c, 1, Integer::sum));
            }
        }
        Set<Integer> missing = new TreeSet<>();
        for (int c : normalised(expected)) {
            if (drawn.merge(c, -1, Integer::sum) < 0) {
                missing.add(c);
            }
        }
        return missing.isEmpty() ? null : "not drawn: " + codePoints(missing);
    }

    private static List<Integer> normalised(String text) {
        return BenchmarkSource.compact(Normalizer.normalize(text, Normalizer.Form.NFKC))
                .codePoints().boxed().toList();
    }

    private static String codePoints(Iterable<Integer> characters) {
        StringBuilder out = new StringBuilder();
        for (int c : characters) {
            out.append(out.isEmpty() ? "" : " ").append(String.format(Locale.ROOT, "U+%04X", c));
        }
        return out.toString();
    }

    /** The line "Emoji:" holds five symbols with a space between them. */
    static String emoji(PdfInk ink, int slot) {
        List<Glyph> label = ink.find("Emoji:");
        if (label == null) {
            return "the text around it is not drawn";
        }
        Glyph end = label.get(label.size() - 1);
        List<List<Mark>> symbols = clusters(symbolsNear(ink, end, end.right(), Double.MAX_VALUE));
        if (symbols.size() != EMOJI.size()) {
            return "expected " + EMOJI.size() + " separate symbols but found " + symbols.size();
        }
        return symbol(EMOJI.get(slot), symbols.get(slot));
    }

    private static String emojiInTable(PdfInk ink) {
        List<Glyph> first = ink.find("High-quality vector output");
        List<Glyph> second = ink.findAfter(first, "Editable Word documents");
        for (List<Glyph> description : java.util.Arrays.asList(first, second)) {
            List<Glyph> status = ink.findAfter(description, "Complete");
            if (status == null) {
                return "the text around it is not drawn";
            }
            Glyph start = status.get(0);
            List<Mark> marks = new ArrayList<>(symbolsNear(ink, start, start.x() - 2.5 * start.size(), start.x()));
            marks.removeAll(description);
            String problem = symbol("✅", marks);
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }

    /** Characters, shapes and images beside {@code text}, without cell borders or backgrounds. */
    private static List<Mark> symbolsNear(PdfInk ink, Glyph text, double left, double right) {
        double low = text.baseline() - 0.4 * text.size();
        double high = text.baseline() + 1.1 * text.size();
        return ink.marks().stream()
                .filter(m -> m.page() == text.page() && m.bounds().getCenterY() > low && m.bounds().getCenterY() < high)
                .filter(m -> m.bounds().getMinX() >= left - 0.1 && m.bounds().getMaxX() <= right + 0.1)
                .filter(m -> m.bounds().getWidth() < 2 * text.size() && m.bounds().getHeight() < 1.6 * text.size())
                .filter(m -> !(m instanceof Glyph g) || !BenchmarkSource.compact(g.text()).isEmpty())
                .toList();
    }

    private static List<List<Mark>> clusters(List<Mark> marks) {
        List<Mark> sorted = new ArrayList<>(marks);
        sorted.sort(Comparator.comparingDouble(m -> m.bounds().getMinX()));
        List<List<Mark>> out = new ArrayList<>();
        double end = Double.NEGATIVE_INFINITY;
        for (Mark mark : sorted) {
            if (mark.bounds().getMinX() > end + 1) {
                out.add(new ArrayList<>());
            }
            out.get(out.size() - 1).add(mark);
            end = Math.max(end, mark.bounds().getMaxX());
        }
        return out;
    }

    /** A variation selector is part of the symbol. It needs no glyph, but it must not become one. */
    private static String symbol(String emoji, List<Mark> marks) {
        List<Glyph> glyphs = marks.stream().filter(m -> m instanceof Glyph).map(m -> (Glyph) m)
                .sorted(Comparator.comparingInt(Glyph::order)).toList();
        Set<Integer> drawn = new HashSet<>();
        long replaced = glyphs.stream().filter(Glyph::isReplaced).count();
        glyphs.stream().filter(g -> !g.isReplaced()).forEach(g -> g.text().codePoints().forEach(drawn::add));
        if (replaced > 0) {
            List<Integer> missing = emoji.codePoints().boxed().filter(c -> !drawn.contains(c)).toList();
            return "not drawn: " + codePoints(missing);
        }
        boolean asText = emoji.codePoints().allMatch(c -> c == 0xFE0F || drawn.contains(c));
        boolean asPicture = glyphs.isEmpty() && !marks.isEmpty();
        return asText || asPicture ? null : "neither the emoji nor a replacement is drawn";
    }

    private static String otherReplacedCharacters(PdfInk ink) {
        Set<Integer> checkedElsewhere = new HashSet<>();
        for (List<Glyph> region : java.util.Arrays.asList(
                ink.between("Document generation engine.", "Deutsch:"),
                ink.between("€99.99,", "500"),
                ink.between("© ® ™ ±", "Punctuation:"),
                ink.between("Größenänderung.", "Emoji:"),
                ink.find("Emoji:") == null ? null : ink.line(ink.find("Emoji:").get(0)),
                ink.between("vector output", "Complete"),
                ink.between("Word documents", "Complete"))) {
            if (region != null) {
                region.forEach(g -> checkedElsewhere.add(g.order()));
            }
        }
        List<Glyph> replaced = ink.glyphs().stream()
                .filter(g -> g.isReplaced() && !checkedElsewhere.contains(g.order())).toList();
        return replaced.isEmpty() ? null : "replaced characters in: " + PdfInk.text(ink.line(replaced.get(0)));
    }

    // ---- text ----

    private void text() {
        on("pdf.bold-and-italic", Reads.POSITIONS, "bold, italic and bold italic text use their own faces",
                PdfChecks::boldAndItalic, WHOLE, 1);
        on("pdf.strikethrough", Reads.POSITIONS, "strikethrough text has a line through it",
                PdfChecks::strikethrough, WHOLE, 1);
        on("pdf.inline-code", Reads.POSITIONS, "inline code has a background", PdfChecks::inlineCode, WHOLE, 1);
        on("pdf.hard-line-breaks-in-metadata", Reads.POSITIONS, "each metadata field starts a new line",
                ink -> hardBreaks(ink, "Author:", "Purpose:"), WHOLE, 0);
        on("pdf.hard-line-breaks-in-paragraph", Reads.POSITIONS, "each hard line break starts a new line",
                ink -> hardBreaks(ink, "Second line.", "Third line."), WHOLE, 3);
    }

    private static final String FORMATTED = "This paragraph contains bold text, italic text, bold and italic text,"
            + "strikethrough text and inline code.";

    private static String boldAndItalic(PdfInk ink) {
        List<Glyph> sentence = ink.find(FORMATTED);
        if (sentence == null) {
            return "the sentence is not drawn";
        }
        String text = PdfInk.text(sentence);
        List<String> fonts = new ArrayList<>();
        for (String part : List.of("Thisparagraph", "boldtext", "italictext", "boldanditalictext")) {
            fonts.add(sentence.get(text.indexOf(part)).font());
        }
        return new HashSet<>(fonts).size() == 4 ? null : "regular, bold, italic and bold italic are not four faces";
    }

    private static String strikethrough(PdfInk ink) {
        List<Glyph> sentence = ink.find(FORMATTED);
        if (sentence == null) {
            return "the sentence is not drawn";
        }
        Glyph struck = sentence.get(PdfInk.text(sentence).indexOf("strikethroughtext"));
        return hasLine(ink, struck, 0.1, 0.6) ? null : "there is no line through the strikethrough text";
    }

    private static String inlineCode(PdfInk ink) {
        List<Glyph> sentence = ink.find(FORMATTED);
        if (sentence == null) {
            return "the sentence is not drawn";
        }
        Glyph code = sentence.get(PdfInk.text(sentence).indexOf("inlinecode"));
        return hasBackground(ink, code) ? null : "the inline code has no background";
    }

    /** A thin line across {@code glyph}, between two heights given as parts of the font size. */
    private static boolean hasLine(PdfInk ink, Glyph glyph, double low, double high) {
        double middle = glyph.x() + glyph.width() / 2;
        return ink.marks().stream().anyMatch(m -> m.page() == glyph.page()
                && (m instanceof Fill || m instanceof Stroke) && m.bounds().getHeight() < 2
                && m.bounds().getMinX() <= middle && m.bounds().getMaxX() >= middle
                && m.bounds().getCenterY() > glyph.baseline() + low * glyph.size()
                && m.bounds().getCenterY() < glyph.baseline() + high * glyph.size());
    }

    /** An earlier fill behind {@code glyph} that is not white. */
    private static boolean hasBackground(PdfInk ink, Glyph glyph) {
        return ink.marks().stream().anyMatch(m -> m instanceof Fill fill && fill.page() == glyph.page()
                && fill.order() < glyph.order() && (fill.rgb() & 0xFFFFFF) != 0xFFFFFF
                && fill.bounds().contains(glyph.x() + glyph.width() / 2, glyph.baseline() + 0.2 * glyph.size()));
    }

    private static String hardBreaks(PdfInk ink, String... starts) {
        List<String> lost = new ArrayList<>();
        for (String start : starts) {
            List<Glyph> found = ink.find(start);
            if (found == null) {
                return "not drawn: " + start;
            }
            if (ink.line(found.get(0)).get(0) != found.get(0)) {
                lost.add(start);
            }
        }
        return lost.isEmpty() ? null : "no line break before: " + String.join(" | ", lost);
    }

    // ---- lists ----

    static final List<String> NUMBERED = List.of("1. Parse the source", "2. Build the document", "1. Resolve styles",
            "2. Calculate element", "3. Validate the layout", "3. Render the document", "4. Export the final",
            "7. Seventh item", "8. Eighth item", "9. Ninth item");
    static final List<String> TASKS = List.of("Implement Markdown parser", "Generate PDF documents",
            "Validate Word compatibility", "Complete performance benchmarks");

    private void lists() {
        on("pdf.list-numbers", Reads.POSITIONS, "each number stands on the line of its item",
                ink -> numbers(ink, NUMBERED), WHOLE, 2);
        check("pdf.list-numbers-of-nested-blocks", Reads.POSITIONS, "each number stands on the line of its item")
                .on(renders.pdf(WHOLE, 9), ink -> numbers(ink, List.of("1. Document preparation",
                        "2. Document generation", "3. Final validation")));
        on("pdf.list-nesting", Reads.POSITIONS, "each list level is indented more than the one above it",
                PdfChecks::nesting, WHOLE, 2);
        on("pdf.list-markers", Reads.POSITIONS,
                "bullets and task boxes are drawn, and done tasks differ from open ones",
                PdfChecks::markers, WHOLE, 2);
        check("pdf.list-item-spacing", Reads.POSITIONS,
                "tight bulleted and numbered lists have the same item spacing (pinned fonts)")
                .on(renders.pdfWithPinnedFonts(WHOLE, 2), PdfChecks::itemSpacing);
    }

    private static String numbers(PdfInk ink, List<String> items) {
        for (String item : items) {
            String label = item.substring(0, item.indexOf(' '));
            String wanted = item.substring(label.length()).strip();
            boolean found = false;
            for (List<Glyph> text = ink.find(wanted); text != null && !found; text = ink.findAfter(text, wanted)) {
                found = PdfInk.text(ink.line(text.get(0))).startsWith(label + BenchmarkSource.compact(wanted));
            }
            if (!found) {
                return "the number is not on the line of its item: " + item;
            }
        }
        return null;
    }

    private static String nesting(PdfInk ink) {
        List<Glyph> outer = ink.findAfter(ink.find("Unordered List"), "Document generation");
        List<Glyph> middle = ink.findAfter(outer, "PDF export");
        List<Glyph> inner = ink.findAfter(middle, "Embedded fonts");
        if (inner == null) {
            return "the list is not drawn";
        }
        return middle.get(0).x() > outer.get(0).x() + 5 && inner.get(0).x() > middle.get(0).x() + 5
                ? null : "nested items are not indented";
    }

    private static String markers(PdfInk ink) {
        List<Glyph> list = ink.find("Unordered List");
        for (String item : List.of("Document generation", "PDF export", "Embedded fonts", "Image rendering")) {
            List<Glyph> text = ink.findAfter(list, item);
            if (text == null || marker(ink, text.get(0)).isEmpty()) {
                return "no bullet before: " + item;
            }
        }
        List<String> boxes = new ArrayList<>();
        for (String task : TASKS) {
            List<Glyph> text = ink.find(task);
            if (text == null || marker(ink, text.get(0)).isEmpty()) {
                return "no box before: " + task;
            }
            boxes.add(marker(ink, text.get(0)));
        }
        return boxes.get(0).equals(boxes.get(1)) && boxes.get(2).equals(boxes.get(3))
                && !boxes.get(0).equals(boxes.get(2)) ? null : "done and open tasks do not differ as expected";
    }

    /** The kinds of marks to the left of an item, relative to its text. */
    private static String marker(PdfInk ink, Glyph text) {
        StringBuilder out = new StringBuilder();
        for (Mark mark : symbolsNear(ink, text, text.x() - 3 * text.size(), text.x())) {
            out.append(mark instanceof Glyph glyph ? glyph.text() : mark.getClass().getSimpleName()).append(' ');
        }
        return out.toString();
    }

    private static String itemSpacing(PdfInk ink) {
        return itemSpacing(distanceOnOnePage(ink, BULLET_PAIRS), distanceOnOnePage(ink, NUMBER_PAIRS));
    }

    /** Consecutive items. If a page break falls between the first two, the next pair is used. */
    private static final String[][] BULLET_PAIRS = {{"Presentation generation", "Image rendering"},
            {"Embedded fonts", "Vector graphics"}};
    private static final String[][] NUMBER_PAIRS = {{"Render the document.", "Export the final file."},
            {"Seventh item", "Eighth item"}};

    private static Double distanceOnOnePage(PdfInk ink, String[][] pairs) {
        for (String[] pair : pairs) {
            Double distance = distance(ink, pair[0], pair[1]);
            if (distance != null) {
                return distance;
            }
        }
        return null;
    }

    /** One description for PDF and DOCX, in points. */
    static String itemSpacing(Double bullets, Double numbers) {
        if (bullets == null || numbers == null) {
            return "the items are not found on one page";
        }
        if (Math.abs(bullets - numbers) <= 0.5) {
            return null;
        }
        return bullets > numbers ? "bulleted items are further apart than numbered items"
                : "numbered items are further apart than bulleted items";
    }

    /** The distance between the baselines of two consecutive texts, or {@code null}. */
    private static Double distance(PdfInk ink, String first, String second) {
        List<Glyph> a = ink.find(first);
        List<Glyph> b = ink.findAfter(a, second);
        return b == null || a.get(0).page() != b.get(0).page() ? null : a.get(0).baseline() - b.get(0).baseline();
    }

    /** Where the number, the item text and the item's following paragraph start. */
    static String hangingIndent(PdfInk ink) {
        // A row of the long table before this section has the same text as one of the items.
        List<Glyph> section = ink.find("9. Complex Nested Elements");
        for (String[] item : HANGING_ITEMS) {
            List<Glyph> text = ink.findAfter(section, item[1]);
            List<Glyph> next = ink.findAfter(text, item[2]);
            if (next == null) {
                return "the item is not drawn";
            }
            Glyph number = ink.line(text.get(0)).get(0);
            String problem = hangingIndent(number.x(), text.get(0).x(), next.get(0).x());
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }

    static final String[][] HANGING_ITEMS = {
            {"1.", "Document preparation", "The following configuration defines"},
            {"3.", "Final validation", "Verify the exported document"}};

    /** One description for PDF and DOCX. */
    static String hangingIndent(double number, double text, double next) {
        if (Math.abs(next - text) <= 0.5) {
            return null;
        }
        return Math.abs(next - number) <= 0.5
                ? "a following paragraph starts under the number instead of under the item text"
                : "a following paragraph starts neither under the number nor under the item text";
    }

    // ---- quotes and code ----

    private void quotesAndCode() {
        on("pdf.quotes", Reads.POSITIONS, "a quote has a background and a nested quote is indented more",
                PdfChecks::quotes, WHOLE, 3);
        BenchmarkCheck layout = check("pdf.code-layout", Reads.POSITIONS,
                "every code character is in its source column and empty lines take up space");
        for (int number : new int[]{WHOLE, 4, 9}) {
            List<BenchmarkSource.Code> blocks = BenchmarkSource.codeBlocks(renders.source(number)).stream()
                    .filter(c -> !c.language().equals("mermaid") && !c.text().startsWith("String message")).toList();
            layout.on(renders.pdf(number), ink -> codeLayout(ink, blocks));
        }
        check("pdf.code-line-spacing", Reads.POSITIONS,
                "code lines are at least one font size apart (pinned fonts)")
                .on(renders.pdfWithPinnedFonts(WHOLE, 4), ink -> lineSpacing(ink, "d.id,", "d.title,"));
        check("pdf.wrapped-code-line-spacing", Reads.POSITIONS,
                "the lines of a wrapped code line are at least one font size apart (pinned fonts)")
                .on(renders.pdfWithPinnedFonts(WHOLE, 4), PdfChecks::wrappedCodeSpacing);
        on("pdf.code-words", Reads.POSITIONS, "no word that fits on a line is split", PdfChecks::codeWords,
                WHOLE, 4);
        on("pdf.code-line-start", Reads.POSITIONS, "a long code line fills its first line",
                PdfChecks::codeLineStart, WHOLE, 4);
    }

    private static final String LONG_CODE = "String message = \"This is an intentionally long line of source code "
            + "designed to test horizontal overflow, automatic wrapping, clipping and page boundary handling in "
            + "document rendering engines.\";";

    private static String quotes(PdfInk ink) {
        List<Glyph> outer = ink.find("This is the first level");
        List<Glyph> inner = ink.find("This is a nested quotation");
        List<Glyph> back = ink.find("Back to the first level");
        if (outer == null || inner == null || back == null) {
            return "a quote is not drawn";
        }
        if (!hasBackground(ink, outer.get(0)) || !hasBackground(ink, inner.get(0))) {
            return "a quote has no background";
        }
        return inner.get(0).x() > outer.get(0).x() + 5 && Math.abs(outer.get(0).x() - back.get(0).x()) < 0.5
                ? null : "the nested quote is not indented as expected";
    }

    private static String codeLayout(PdfInk ink, List<BenchmarkSource.Code> blocks) {
        for (BenchmarkSource.Code block : blocks) {
            List<Glyph> glyphs = ink.find(block.text());
            String first = block.lines().get(0);
            if (glyphs == null) {
                return "a code block is not drawn as one text: " + first;
            }
            if (!hasBackground(ink, glyphs.get(0))) {
                return "a code block has no background: " + first;
            }
            double left = glyphs.get(0).x();
            double width = glyphs.get(0).width();
            int at = 0;
            Glyph above = null;
            boolean emptyLine = false;
            double step = Double.MAX_VALUE;
            List<Double> acrossEmptyLines = new ArrayList<>();
            for (String line : block.lines()) {
                if (line.isBlank()) {
                    emptyLine = true;
                    continue;
                }
                Glyph start = glyphs.get(at);
                for (int column = 0; column < line.length(); column++) {
                    if (!BenchmarkSource.isBlank(line.charAt(column))) {
                        Glyph glyph = glyphs.get(at++);
                        if (Math.abs(glyph.x() - left - column * width) > 0.5
                                || Math.abs(glyph.baseline() - start.baseline()) > 0.1) {
                            return "a code character is not in its column: " + line;
                        }
                    }
                }
                if (above != null && above.page() == start.page()) {
                    double distance = above.baseline() - start.baseline();
                    if (emptyLine) {
                        acrossEmptyLines.add(distance);
                    } else {
                        step = Math.min(step, distance);
                    }
                }
                above = start;
                emptyLine = false;
            }
            for (double distance : acrossEmptyLines) {
                if (distance < 1.5 * step) {
                    return "an empty code line takes up no space: " + first;
                }
            }
        }
        return null;
    }

    private static String lineSpacing(PdfInk ink, String first, String second) {
        List<Glyph> a = ink.find(first);
        Double distance = distance(ink, first, second);
        return distance == null ? "the lines are not found on one page" : lineSpacing(distance, a.get(0).size());
    }

    /**
     * One description for PDF and DOCX. One digit is enough to notice a clearly different
     * spacing, and a twip more or less in DOCX does not change it.
     */
    static String lineSpacing(double distance, double size) {
        return distance >= size - 0.01 ? null
                : String.format(Locale.ROOT, "lines are about %.1f of the font size apart", distance / size);
    }

    private static String wrappedCodeSpacing(PdfInk ink) {
        List<Glyph> code = ink.find(LONG_CODE);
        if (code == null) {
            return "the long code line is not drawn";
        }
        double least = Double.MAX_VALUE;
        for (int i = 1; i < code.size(); i++) {
            double distance = code.get(i - 1).baseline() - code.get(i).baseline();
            if (code.get(i).page() == code.get(i - 1).page() && distance > 1) {
                least = Math.min(least, distance);
            }
        }
        return least == Double.MAX_VALUE ? "the long code line does not wrap"
                : lineSpacing(least, code.get(0).size());
    }

    private static String codeWords(PdfInk ink) {
        List<Glyph> code = ink.find(LONG_CODE);
        if (code == null) {
            return "the long code line is not drawn";
        }
        for (int i = 1; i < code.size(); i++) {
            boolean oneWord = Character.isLetter(code.get(i - 1).text().charAt(0))
                    && Character.isLetter(code.get(i).text().charAt(0)) && sourceNeighbours(i);
            if (oneWord && Math.abs(code.get(i - 1).baseline() - code.get(i).baseline()) > 1) {
                return "a word that fits on a line is split";
            }
        }
        return null;
    }

    /** Whether character {@code i} of the long line, counted without blanks, follows the one before directly. */
    private static boolean sourceNeighbours(int i) {
        int count = -1;
        for (int at = 0; at < LONG_CODE.length(); at++) {
            if (LONG_CODE.charAt(at) != ' ' && ++count == i) {
                return LONG_CODE.charAt(at - 1) != ' ';
            }
        }
        throw new IllegalStateException("no character " + i);
    }

    private static String codeLineStart(PdfInk ink) {
        List<Glyph> code = ink.find(LONG_CODE);
        if (code == null) {
            return "the long code line is not drawn";
        }
        String text = PdfInk.text(code);
        Glyph equals = code.get(text.indexOf('='));
        Glyph string = code.get(text.indexOf("This") + 3);
        return Math.abs(equals.baseline() - string.baseline()) < 1 ? null
                : "the line breaks after \"String message =\" although the next word fits";
    }

    // ---- tables ----

    private void tables() {
        on("pdf.table-rows", Reads.POSITIONS,
                "the 40 rows of the long table are each drawn once, in order, on a single page",
                PdfChecks::rows, WHOLE, 8);
        on("pdf.table-header-repeated", Reads.PAGES, "the header is above the rows on every page of the table",
                PdfChecks::repeatedHeader, WHOLE, 8);
        on("pdf.table-column-widths", Reads.POSITIONS, "the ID column is narrower than the Description column",
                PdfChecks::columnWidths, WHOLE, 8);
        on("pdf.table-alignment", Reads.POSITIONS, "columns are left-aligned, centred and right-aligned",
                PdfChecks::alignment, WHOLE, 5);
        on("pdf.table-row-lines", Reads.POSITIONS, "no background covers part of a line between rows",
                PdfChecks::rowLines, WHOLE, 5, 8, 9);
        on("pdf.table-in-list-item", Reads.POSITIONS,
                "the table in the list starts at or after the item and ends inside the text area",
                this::tableInItem, WHOLE, 9);
        check("pdf.table-cell-line-spacing", Reads.POSITIONS,
                "lines in a cell are at least one font size apart (pinned fonts)")
                .on(renders.pdfWithPinnedFonts(WHOLE, 5), PdfChecks::cellLineSpacing);
        check("pdf.table-code-covered", Reads.POSITIONS,
                "no background covers the long identifier (pinned fonts). It is checked on A5 because it is "
                        + "wider than any A5 column and so always wraps. On A4 it could fit on one line with "
                        + "wider columns, and the check would pass without a fix")
                .on(renders.pdfWithPinnedFontsOnA5(5), PdfChecks::identifierCovered);
    }

    private static List<List<Glyph>> tableRows(PdfInk ink) {
        List<List<Glyph>> out = new ArrayList<>();
        List<String> text = BenchmarkSource.expectedText(8);
        for (String row : text.subList(2, text.size())) {
            out.add(ink.find(row));
        }
        return out;
    }

    private static String rows(PdfInk ink) {
        List<String> text = BenchmarkSource.expectedText(8);
        List<List<Glyph>> rows = tableRows(ink);
        Glyph previous = null;
        for (int i = 0; i < rows.size(); i++) {
            String name = text.get(i + 2).substring(0, 2);
            List<Glyph> row = rows.get(i);
            if (row == null || ink.count(text.get(i + 2)) != 1) {
                return "not drawn exactly once: row " + name;
            }
            Glyph first = row.get(0);
            if (row.stream().anyMatch(g -> g.page() != first.page())) {
                return "split between pages: row " + name;
            }
            if (previous != null && (first.page() < previous.page()
                    || first.page() == previous.page() && first.baseline() >= previous.baseline())) {
                return "out of order: row " + name;
            }
            previous = first;
        }
        return rows.size() == 40 ? null : "expected 40 rows but found " + rows.size();
    }

    private static String repeatedHeader(PdfInk ink) {
        Map<Integer, Glyph> firstOnPage = new HashMap<>();
        for (List<Glyph> row : tableRows(ink)) {
            if (row == null) {
                return "a row is not drawn";
            }
            firstOnPage.putIfAbsent(row.get(0).page(), row.get(0));
        }
        if (firstOnPage.size() < 2) {
            return "the long table does not continue on another page";
        }
        int missing = 0;
        for (Glyph first : firstOnPage.values()) {
            boolean header = false;
            for (List<Glyph> h = ink.find(TABLE_8_HEADER); h != null; h = ink.findAfter(h, TABLE_8_HEADER)) {
                header |= h.get(0).page() == first.page() && h.get(0).baseline() > first.baseline();
            }
            missing += header ? 0 : 1;
        }
        if (missing == 0) {
            return null;
        }
        return missing == firstOnPage.size() - 1 ? "the header is only on the first page of the table"
                : "the header is missing on some pages of the table";
    }

    private static String columnWidths(PdfInk ink) {
        List<Glyph> header = ink.find(TABLE_8_HEADER);
        if (header == null) {
            return "the header is not drawn";
        }
        Fill id = cell(ink, header.get(0));
        Fill description = cell(ink, header.get(header.size() - 1));
        if (id == null || description == null) {
            return "the header cells have no background";
        }
        return columnWidths(id.bounds().getWidth(), description.bounds().getWidth());
    }

    /** One description for PDF and DOCX, in points. */
    static String columnWidths(double id, double description) {
        if (id < description - 1) {
            return null;
        }
        return id < description + 1 ? "the ID column is as wide as the Description column"
                : "the ID column is wider than the Description column";
    }

    /** The smallest fill behind a glyph, which is its cell. */
    private static Fill cell(PdfInk ink, Glyph glyph) {
        return ink.marks().stream().filter(m -> m instanceof Fill).map(m -> (Fill) m)
                .filter(f -> f.page() == glyph.page() && f.order() < glyph.order()
                        && f.bounds().contains(glyph.x() + glyph.width() / 2, glyph.baseline()))
                .min(Comparator.comparingDouble(f -> f.bounds().getWidth() * f.bounds().getHeight())).orElse(null);
    }

    private static String alignment(PdfInk ink) {
        List<List<Glyph>> left = new ArrayList<>();
        List<List<Glyph>> centre = new ArrayList<>();
        List<List<Glyph>> right = new ArrayList<>();
        List<Glyph> previous = ink.find("Column Alignment");
        for (String[] row : new String[][]{{"Left aligned", "Center aligned", "Right aligned"},
                {"Alpha", "Beta", "100"}, {"Gamma", "Delta", "200"}, {"Epsilon", "Zeta", "300"}}) {
            for (int column = 0; column < 3; column++) {
                previous = ink.findAfter(previous, row[column]);
                if (previous == null) {
                    return "not drawn: " + row[column];
                }
                List.of(left, centre, right).get(column).add(previous);
            }
        }
        boolean aligned = same(left, g -> g.get(0).x())
                && same(centre, g -> (g.get(0).x() + g.get(g.size() - 1).right()) / 2)
                && same(right, g -> g.get(g.size() - 1).right());
        return aligned ? null : "a column is not aligned as its source says";
    }

    private static boolean same(List<List<Glyph>> cells, java.util.function.ToDoubleFunction<List<Glyph>> edge) {
        double first = edge.applyAsDouble(cells.get(0));
        return cells.stream().allMatch(c -> Math.abs(edge.applyAsDouble(c) - first) <= 0.5);
    }

    /**
     * Looks at each horizontal line and the fills over it, unless the line is drawn again after
     * them. A fill drawn before the line needs no test of its own: the line itself is then drawn
     * after the fill.
     */
    static String rowLines(PdfInk ink) {
        List<Stroke> lines = ink.marks().stream().filter(m -> m instanceof Stroke).map(m -> (Stroke) m)
                .filter(s -> s.bounds().getHeight() < 0.01 && s.bounds().getWidth() > 20).toList();
        Set<Long> percent = new TreeSet<>();
        for (Stroke line : lines) {
            double low = line.bounds().getY() - line.lineWidth() / 2;
            for (Mark mark : ink.marks()) {
                if (!(mark instanceof Fill fill) || fill.page() != line.page() || !fill.opaque()) {
                    continue;
                }
                double across = Math.min(fill.bounds().getMaxX(), line.bounds().getMaxX())
                        - Math.max(fill.bounds().getMinX(), line.bounds().getMinX());
                double covered = Math.min(fill.bounds().getMaxY(), low + line.lineWidth())
                        - Math.max(fill.bounds().getMinY(), low);
                boolean drawnAgain = lines.stream().anyMatch(s -> s.page() == line.page()
                        && s.order() > fill.order() && Math.abs(s.bounds().getY() - line.bounds().getY()) < 0.05
                        && s.bounds().getMinX() < fill.bounds().getMaxX() - 1
                        && s.bounds().getMaxX() > fill.bounds().getMinX() + 1);
                if (across > 1 && covered > 0.05 * line.lineWidth() && !drawnAgain) {
                    percent.add(Math.round(covered / line.lineWidth() * 10) * 10);
                }
            }
        }
        if (lines.isEmpty()) {
            return "no lines between rows are found";
        }
        return percent.isEmpty() ? null
                : "later backgrounds cover part of the thickness of row lines, in percent: " + percent;
    }

    private String tableInItem(PdfInk ink) {
        List<Glyph> item = ink.findAfter(ink.find("Configuration should be validated"), "Document generation");
        List<Glyph> header = ink.findAfter(item, "Parameter Value");
        if (header == null) {
            return "the table in the list is not drawn";
        }
        Fill first = cell(ink, header.get(0));
        Fill last = cell(ink, header.get(header.size() - 1));
        if (first == null || last == null) {
            return "the header cells have no background";
        }
        double end = ink.pages().get(0).width() - renders.theme().tokens().page().margin().right();
        if (first.bounds().getMinX() < ink.line(item.get(0)).get(0).x() - 0.5) {
            return "the table starts before its list item";
        }
        return last.bounds().getMaxX() > end + 0.5 ? "the table ends outside the text area" : null;
    }

    private static String cellLineSpacing(PdfInk ink) {
        // The whole text is wider than the A4 text area, so it wraps whatever the column width is.
        List<Glyph> cell = ink.find(LONG_CELL);
        if (cell == null) {
            return "the cell text is not drawn";
        }
        for (Glyph glyph : cell) {
            double distance = cell.get(0).baseline() - glyph.baseline();
            if (distance > 1) {
                return lineSpacing(distance, glyph.size());
            }
        }
        return "the cell text does not wrap";
    }

    private static String identifierCovered(PdfInk ink) {
        List<Glyph> identifier = ink.find(LONG_IDENTIFIER);
        if (identifier == null) {
            return "the identifier is not drawn in full";
        }
        if (identifier.stream().allMatch(g -> Math.abs(g.baseline() - identifier.get(0).baseline()) < 1)) {
            return "the identifier does not wrap";
        }
        return covered(ink, identifier).isEmpty() ? null : "a later background covers part of the identifier";
    }

    // ---- images ----

    private void images() {
        String landscape = renders.block("### Landscape Image", "### Small Image");
        on("pdf.images", Reads.POSITIONS,
                "both images are drawn with the right proportions and no wider than the text area",
                this::proportions, WHOLE, 6);
        on("pdf.small-image-size", Reads.POSITIONS, "the small image is not enlarged",
                this::smallImage, WHOLE, 6);
        check("pdf.landscape-image-space", Reads.POSITIONS,
                "there is no large empty space around the landscape image. It is rendered with its heading and "
                        + "caption only, so that no page break falls between them")
                .on(renders.pdfOfBlock("landscape image", landscape), PdfChecks::landscapeSpace);
    }

    private static Image image(PdfInk ink, int pixelWidth) {
        return ink.marks().stream().filter(m -> m instanceof Image i && i.pixelWidth() == pixelWidth)
                .map(m -> (Image) m).findFirst().orElse(null);
    }

    private String proportions(PdfInk ink) {
        for (int[] size : new int[][]{{1200, 750}, {32, 32}}) {
            Image image = image(ink, size[0]);
            if (image == null) {
                return "not drawn: the image that is " + size[0] + " pixels wide";
            }
            String problem = proportions(size, image.bounds().getWidth(), image.bounds().getHeight(), textWidth());
            if (problem != null) {
                return problem;
            }
        }
        return null;
    }

    /** One description for PDF and DOCX, in points. */
    static String proportions(int[] pixels, double width, double height, double textWidth) {
        String name = "the image that is " + pixels[0] + " pixels wide";
        if (Math.abs(width / height - (double) pixels[0] / pixels[1]) > 0.01) {
            return "wrong proportions: " + name;
        }
        return width > textWidth + 0.5 ? "wider than the text area: " + name : null;
    }

    private double textWidth() {
        var page = renders.theme().tokens().page();
        return page.pageSize().width() - page.margin().left() - page.margin().right();
    }

    private String smallImage(PdfInk ink) {
        Image image = image(ink, 32);
        return image == null ? "the small image is not drawn"
                : smallImage(image.bounds().getWidth(), renders.theme().tokens().page().contentWidth());
    }

    /** One description for PDF and DOCX, in points. One pixel may be at most one point. */
    static String smallImage(double width, double contentWidth) {
        if (width <= 32.5) {
            return null;
        }
        return Math.abs(width - contentWidth) < 1 ? "the small image is stretched to the full content width"
                : "the small image is enlarged, but not to the full content width";
    }

    /** Normal spacing is far below 36 pt. */
    private static String landscapeSpace(PdfInk ink) {
        Image image = image(ink, 1200);
        List<Glyph> heading = ink.find("Landscape Image");
        List<Glyph> caption = ink.find("Figure 1.");
        if (image == null || heading == null || caption == null || ink.pages().size() != 1) {
            return "the image, its heading and its caption are not on one page";
        }
        Glyph below = caption.get(0);
        return space(heading.get(0).baseline() - image.bounds().getMaxY() > 36,
                image.bounds().getMinY() - below.baseline() - below.size() > 36);
    }

    /** One description for PDF and DOCX. */
    static String space(boolean above, boolean below) {
        if (above && below) {
            return "there is a large empty space above and below the landscape image";
        }
        if (above || below) {
            return "there is a large empty space " + (above ? "above" : "below") + " the landscape image";
        }
        return null;
    }

    // ---- extensions ----

    static final String INLINE_FORMULA = "$E = mc^2$";
    static final String BLOCK_FORMULA = "\\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}";
    static final String FOOTNOTE = "Layout calculations determine the position and dimensions of document elements.";

    private void extensions() {
        on("pdf.underline-tag", Reads.POSITIONS, "<u> underlines its text", ink -> {
            String shown = shownTags(ink.drawnText(), "<u>", "</u>");
            List<Glyph> text = ink.find("underlined text");
            if (shown != null || text == null) {
                return shown != null ? shown : "the text is not drawn";
            }
            return hasLine(ink, text.get(0), -0.4, 0.05) ? null : "the text is not underlined";
        }, WHOLE, 7);
        on("pdf.mark-tag", Reads.POSITIONS, "<mark> highlights its text", ink -> {
            String shown = shownTags(ink.drawnText(), "<mark>", "</mark>");
            List<Glyph> text = ink.find("Highlighted text");
            if (shown != null || text == null) {
                return shown != null ? shown : "the text is not drawn";
            }
            return hasBackground(ink, text.get(0)) ? null : "the text is not highlighted";
        }, WHOLE, 7);
        on("pdf.sub-tag", Reads.POSITIONS, "<sub> lowers and shrinks its text",
                ink -> script(ink, "sub", "H2O and x", 0, -1), WHOLE, 7);
        on("pdf.sup-tag", Reads.POSITIONS, "<sup> raises and shrinks its text",
                ink -> script(ink, "sup", "and x2", 3, 1), WHOLE, 7);
        on("pdf.inline-formula", Reads.POSITIONS, "the inline formula is drawn as a formula",
                PdfChecks::inlineFormula, WHOLE, 7);
        on("pdf.block-formula", Reads.POSITIONS, "the block formula is drawn as a formula",
                PdfChecks::blockFormula, WHOLE, 7);
        on("pdf.mermaid", Reads.POSITIONS, "the Mermaid diagram is drawn as a diagram", this::mermaid, WHOLE, 7);
        on("pdf.footnote", Reads.STRUCTURE, "the footnote text is drawn and its marker links to it",
                PdfChecks::footnote, WHOLE, 7);
        on("pdf.admonitions", Reads.POSITIONS, "both admonitions have a title and a background",
                PdfChecks::admonitions, WHOLE, 7);
    }

    /** One description for PDF and DOCX. */
    static String shownTags(String text, String... tags) {
        List<String> shown = java.util.Arrays.stream(tags).filter(text::contains).toList();
        return shown.isEmpty() ? null : "shown as text: " + String.join(" ", shown);
    }

    /** Compares the 2 in {@code text} with the glyph before it. */
    private static String script(PdfInk ink, String tag, String text, int base, int direction) {
        String shown = shownTags(ink.drawnText(), "<" + tag + ">", "</" + tag + ">");
        List<Glyph> found = ink.find(text);
        if (shown != null || found == null) {
            return shown != null ? shown : "the text is not drawn";
        }
        Glyph letter = found.get(base);
        Glyph two = found.get(base + 1);
        return two.size() < letter.size() - 0.5 && direction * (two.baseline() - letter.baseline()) > 0.5
                ? null : "the 2 is drawn as ordinary text";
    }

    private static String inlineFormula(PdfInk ink) {
        if (ink.draws(INLINE_FORMULA)) {
            return "shown as source";
        }
        List<Glyph> label = ink.find("Inline formula:");
        if (label == null) {
            return "the text before the formula is not drawn";
        }
        if (PdfInk.text(ink.line(label.get(0))).contains("$")) {
            return "part of the source is shown";
        }
        Glyph end = label.get(label.size() - 1);
        boolean drawn = ink.marks().stream().anyMatch(m -> m.page() == end.page()
                && m.bounds().getMinX() > end.right() && Math.abs(m.bounds().getCenterY() - end.baseline()) < end.size()
                && !(m instanceof Glyph g && (g.text().equals(".") || g.text().isBlank())));
        return drawn ? null : "nothing is drawn in its place";
    }

    private static String blockFormula(PdfInk ink) {
        if (ink.draws("$$" + BLOCK_FORMULA + "$$")) {
            return "shown as source";
        }
        if (ink.draws("$$") || ink.draws("\\frac") || ink.draws("\\sqrt")) {
            return "part of the source is shown";
        }
        return drawnBetween(ink, "Inline formula:", "Footnotes") ? null : "nothing is drawn in its place";
    }

    private String mermaid(PdfInk ink) {
        String source = BenchmarkSource.codeBlocks(renders.source(7)).stream()
                .filter(c -> c.language().equals("mermaid")).findFirst().orElseThrow().text();
        if (ink.draws(source)) {
            return "shown as source";
        }
        if (ink.draws("flowchart") || ink.draws("-->")) {
            return "part of the source is shown";
        }
        return drawnBetween(ink, "Mermaid Diagram", "Inline HTML") ? null : "nothing is drawn in its place";
    }

    /** Whether anything is painted below the line of one text and above the other. */
    private static boolean drawnBetween(PdfInk ink, String before, String after) {
        List<Glyph> first = ink.find(before);
        List<Glyph> second = ink.findAfter(first, after);
        if (second == null) {
            return false;
        }
        Glyph top = first.get(0);
        Glyph bottom = second.get(0);
        return ink.marks().stream().anyMatch(m -> {
            boolean below = m.page() > top.page()
                    || m.page() == top.page() && m.bounds().getMaxY() < top.baseline() - 0.4 * top.size();
            boolean above = m.page() < bottom.page()
                    || m.page() == bottom.page() && m.bounds().getMinY() > bottom.baseline() + bottom.size();
            return below && above && !(m instanceof Glyph g && g.text().isBlank());
        });
    }

    private static String footnote(PdfInk ink) {
        List<Glyph> sentence = ink.find("accurate layout calculations.");
        List<Glyph> note = ink.find(FOOTNOTE);
        if (sentence == null || note == null) {
            return "the footnote or its sentence is not drawn";
        }
        Glyph end = sentence.get(sentence.size() - 1);
        for (Link link : ink.links()) {
            boolean atMarker = link.page() == end.page() && link.uri() == null
                    && Math.abs(link.area().getCenterY() - end.baseline()) < end.size()
                    && link.area().getMinX() >= end.right() - 1 && !under(ink, link).isEmpty();
            if (atMarker) {
                return link.targetPage() == note.get(0).page()
                        && Math.abs(link.targetTop() - note.get(0).baseline()) < 40
                        ? null : "the marker does not link to the footnote";
            }
        }
        return "the marker is not a link";
    }

    private static String admonitions(PdfInk ink) {
        for (String text : List.of("Note This is an informational note.",
                "Warning This section tests support for Markdown extensions.")) {
            List<Glyph> found = ink.find(text);
            if (found == null) {
                return "not drawn with its title: " + text;
            }
            if (!hasBackground(ink, found.get(0)) || !hasBackground(ink, found.get(found.size() - 1))) {
                return "no background: " + text;
            }
        }
        return null;
    }
}
