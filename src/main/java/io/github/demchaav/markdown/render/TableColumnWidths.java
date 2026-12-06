package io.github.demchaav.markdown.render;

import com.demcha.compose.GraphCompose;
import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.node.InlineHighlightRun;
import com.demcha.compose.document.node.InlineRun;
import com.demcha.compose.document.node.InlineTextRun;
import com.demcha.compose.document.snapshot.LayoutSnapshotOptions;
import com.demcha.compose.document.snapshot.LayoutTextLineSnapshot;
import com.demcha.compose.document.snapshot.LayoutTypographySnapshot;
import com.demcha.compose.font.FontFamilyDefinition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Column widths that follow a table's content. Each cell is measured as the engine lays it out:
 * its runs, and each of its words, are laid out on one wide page of a separate probe session,
 * and the line widths are read from the session's layout snapshot. The probe session registers
 * the same font families as the document, so a theme's own fonts measure as they are drawn.
 *
 * <p>The table's total width is given; only its share between the columns follows the content
 * (see {@link #share(double, double[], double[], double)}).</p>
 */
final class TableColumnWidths {

    /**
     * Room added to every measured width, in points. The PDF layout keeps a line that is exactly
     * as wide as its column's text area, but DOCX stores column widths rounded to twentieths of a
     * point, which may take a little of that room; one point keeps a measured line whole there.
     */
    static final double SLACK = 1.0;

    /**
     * The narrowest a column's need may be, in points. The engine refuses a fixed column of no
     * width, which an empty column would need with a theme that sets no cell padding.
     */
    static final double MIN_COLUMN = 1.0;

    /** The probe page: wide enough that a cell's text stays on one line, as tall as PDF allows. */
    private static final double PROBE_PAGE = 14_400;

    /** What a column's cells need: their longest line on one line, and their widest word. */
    record Content(double[] natural, double[] word) {
    }

    private TableColumnWidths() {
    }

    /**
     * Measures every column of a table in a new probe session.
     *
     * @param columns the cells of each column, header first; a cell with no runs is empty
     * @param fonts   the font families the document registers
     * @return the natural and the widest-word width of each column, in points
     */
    static Content measure(List<List<RichText>> columns, List<FontFamilyDefinition> fonts) {
        return measure(columns, fonts, TableColumnWidths::probeSession);
    }

    /** As {@link #measure(List, List)}, with the probe session from {@code sessions}; closes it. */
    static Content measure(List<List<RichText>> columns, List<FontFamilyDefinition> fonts,
                           Supplier<DocumentSession> sessions) {
        return measure(columns, names -> {
            try (DocumentSession session = sessions.get()) {
                fonts.forEach(session::registerFontFamily);
                return layOut(names, session);
            }
        }, new HashMap<>());
    }

    /** A new, empty probe session: one wide page, no margins. */
    static DocumentSession probeSession() {
        return GraphCompose.document().pageSize(PROBE_PAGE, PROBE_PAGE).margin(0, 0, 0, 0).create();
    }

    /**
     * One probe session for every measurement of one render, so a document with many tables and
     * lists opens one session, and registers its fonts once, instead of once per table. The
     * session is opened at the first measurement that has text to lay out, and emptied before
     * each later one that lays text out, so a measurement never sees an earlier one's content.
     * Not thread-safe: it belongs to one render, which closes it when it ends.
     *
     * <p>The probe keeps the width of every cell and word it has laid out, by its runs, so a cell
     * or a word that recurs in later tables and lists of the render is laid out once. Runs are
     * records: two run lists are equal only when their text, text styles, backgrounds, link
     * targets and inline images are (a colour, icon or image object only when it is the same
     * object), which is what a laid-out width follows; the probe's fonts are fixed. The widths
     * go with the probe and are dropped when it closes: none outlives the render.</p>
     */
    static final class Probe implements AutoCloseable {

        private final List<FontFamilyDefinition> fonts;
        private final Supplier<DocumentSession> sessions;
        private DocumentSession session;
        /** The width of each run list laid out in this probe, as {@link #layOut} gave it. */
        private final Map<List<InlineRun>, Double> widths = new HashMap<>();

        /**
         * @param fonts    the font families the document registers
         * @param sessions opens the probe session, at most once while the probe is open
         */
        Probe(List<FontFamilyDefinition> fonts, Supplier<DocumentSession> sessions) {
            this.fonts = List.copyOf(fonts);
            this.sessions = sessions;
        }

        /** As {@link TableColumnWidths#measure(List, List)}, in this probe's session. */
        Content measure(List<List<RichText>> columns) {
            return TableColumnWidths.measure(columns, names -> layOut(names, session()), widths);
        }

        private DocumentSession session() {
            if (session == null) {
                DocumentSession opened = sessions.get();
                try {
                    fonts.forEach(opened::registerFontFamily);
                } catch (RuntimeException failure) {
                    try {
                        opened.close();
                    } catch (RuntimeException closing) {
                        failure.addSuppressed(closing);
                    }
                    throw failure;
                }
                session = opened;
            } else {
                session.clear();
            }
            return session;
        }

        /** Closes the probe session, if one was opened, and drops the widths kept. */
        @Override
        public void close() {
            widths.clear();
            DocumentSession opened = session;
            session = null;
            if (opened != null) {
                opened.close();
            }
        }
    }

    /**
     * Measures every column of a table, laying the distinct cells and words out with
     * {@code layOut}: their runs and paragraph names in, each paragraph's text width out. Only the
     * cells and words that {@code known} has no width for are laid out, all in one call; their
     * widths are added to it.
     *
     * @param known the widths of run lists laid out before; the widths found are put in it
     */
    static Content measure(List<List<RichText>> columns,
                           Function<Map<List<InlineRun>, String>, Map<String, Double>> layOut,
                           Map<List<InlineRun>, Double> known) {
        int count = columns.size();
        // The runs to lay out -> their paragraph's name; one entry per distinct cell or word.
        Map<List<InlineRun>, String> names = new LinkedHashMap<>();
        // Per column, per non-empty cell: the cell's name, then its words' names when it has more
        // than one word (a cell of one word is its own widest word).
        List<List<List<String>>> cells = new ArrayList<>();
        for (List<RichText> column : columns) {
            List<List<String>> measured = new ArrayList<>();
            for (RichText cell : column) {
                List<InlineRun> runs = cell.runs();
                if (runs.isEmpty()) {
                    continue;
                }
                List<String> entry = new ArrayList<>();
                entry.add(name(names, runs));
                List<List<InlineRun>> words = words(runs);
                if (words.size() > 1) {
                    words.forEach(word -> entry.add(name(names, word)));
                }
                measured.add(entry);
            }
            cells.add(measured);
        }
        Map<List<InlineRun>, String> missing = new LinkedHashMap<>();
        names.forEach((runs, name) -> {
            if (!known.containsKey(runs)) {
                missing.put(runs, name);
            }
        });
        if (!missing.isEmpty()) {
            Map<String, Double> laidOut = layOut.apply(missing);
            missing.forEach((runs, name) -> known.put(runs, laidOut.getOrDefault(name, 0.0)));
        }
        Map<String, Double> widths = new HashMap<>();
        names.forEach((runs, name) -> widths.put(name, known.get(runs)));
        double[] natural = new double[count];
        double[] word = new double[count];
        for (int c = 0; c < count; c++) {
            for (List<String> entry : cells.get(c)) {
                double whole = widths.getOrDefault(entry.get(0), 0.0);
                natural[c] = Math.max(natural[c], whole);
                double widest = entry.size() == 1 ? whole : 0;
                for (String name : entry.subList(1, entry.size())) {
                    widest = Math.max(widest, widths.getOrDefault(name, 0.0));
                }
                word[c] = Math.max(word[c], widest);
            }
        }
        return new Content(natural, word);
    }

    /**
     * Shares {@code total} points between the columns.
     * <ul>
     *   <li>When every column's content fits on one line, each column gets its natural width and
     *   the rest is shared in proportion to those widths.</li>
     *   <li>Otherwise, when every column can hold its widest word: a column whose content needs
     *   no more than an even share of the width left keeps it on one line (smallest first, while
     *   the other columns can still hold their widest words); the other columns get their widest
     *   word and share the rest in proportion to how much more their content needs.</li>
     *   <li>Otherwise the columns with narrow words still get them, and the columns whose words
     *   are wider than any width left share the rest equally; their words wrap in the cell.</li>
     * </ul>
     * Each need includes the side padding on both sides and, for a column with content,
     * {@link #SLACK}; no need is below {@link #MIN_COLUMN}. The widths add up to {@code total}
     * and are each above zero.
     *
     * @param total   the table's width in points, more than zero
     * @param natural each column's content on one line, in points
     * @param word    each column's widest word, in points
     * @param padding the side padding of a cell, in points
     * @return each column's width in points
     */
    static double[] share(double total, double[] natural, double[] word, double padding) {
        int count = natural.length;
        double[] need = new double[count];
        double[] least = new double[count];
        for (int c = 0; c < count; c++) {
            need[c] = Math.max(MIN_COLUMN, 2 * padding + (natural[c] > 0 ? natural[c] + SLACK : 0));
            least[c] = Math.min(need[c],
                    Math.max(MIN_COLUMN, 2 * padding + (word[c] > 0 ? word[c] + SLACK : 0)));
        }
        double needSum = Arrays.stream(need).sum();
        double leastSum = Arrays.stream(least).sum();
        double[] out = new double[count];
        if (needSum <= total) {
            for (int c = 0; c < count; c++) {
                out[c] = need[c] + (total - needSum) * need[c] / needSum;
            }
        } else if (leastSum <= total) {
            // Columns that need no more than an even share of what is left keep all their content
            // on one line, smallest first, as long as the others can still hold their words.
            Integer[] order = new Integer[count];
            for (int c = 0; c < count; c++) {
                order[c] = c;
            }
            Arrays.sort(order, (a, b) -> Double.compare(need[a], need[b]));
            boolean[] fixed = new boolean[count];
            double left = total;
            double leastLeft = leastSum;
            int open = count;
            for (int c : order) {
                if (need[c] > left / open || left - need[c] < leastLeft - least[c]) {
                    break;
                }
                fixed[c] = true;
                out[c] = need[c];
                left -= need[c];
                leastLeft -= least[c];
                open--;
            }
            // The others hold their widest word and share the rest by how much more they need.
            double flex = 0;
            for (int c = 0; c < count; c++) {
                flex += fixed[c] ? 0 : need[c] - least[c];
            }
            for (int c = 0; c < count; c++) {
                if (!fixed[c]) {
                    // flex is above zero in exact arithmetic; at a rounding edge share evenly.
                    out[c] = least[c] + (left - leastLeft) * (flex > 0 ? (need[c] - least[c]) / flex : 1.0 / open);
                }
            }
        } else {
            double level = level(total, least);
            for (int c = 0; c < count; c++) {
                out[c] = Math.min(least[c], level);
            }
        }
        // Absorb rounding in the last column, so the columns add up to the table's width exactly.
        double others = 0;
        for (int c = 0; c < count - 1; c++) {
            others += out[c];
        }
        out[count - 1] = Math.max(0, total - others);
        return out;
    }

    /** The width {@code L} at which {@code sum(min(least[c], L))} is {@code total}. */
    private static double level(double total, double[] least) {
        double[] sorted = least.clone();
        Arrays.sort(sorted);
        double left = total;
        for (int i = 0; i < sorted.length; i++) {
            double even = left / (sorted.length - i);
            if (even <= sorted[i]) {
                return even;
            }
            left -= sorted[i];
        }
        return sorted[sorted.length - 1];
    }

    private static String name(Map<List<InlineRun>, String> names, List<InlineRun> runs) {
        return names.computeIfAbsent(List.copyOf(runs), key -> "m" + names.size());
    }

    /**
     * Lays every entry out as its own paragraph in {@code session}, which holds nothing else,
     * and returns each paragraph's text width.
     */
    private static Map<String, Double> layOut(Map<List<InlineRun>, String> names, DocumentSession session) {
        Map<String, Double> widths = new HashMap<>();
        session.pageFlow(flow -> flow.addSection("probe", section -> names.forEach((runs, name) ->
                section.addParagraph(paragraph -> paragraph.name(name).inlineRunsMixed(runs)))));
        for (LayoutTypographySnapshot text : session.layoutSnapshot(
                LayoutSnapshotOptions.builder().typography(true).build()).typography()) {
            // The widest line: a cell with line breaks (<br>) is as wide as its widest line.
            // On the probe page a line wraps only past thousands of characters.
            double width = 0;
            for (LayoutTextLineSnapshot line : text.lines()) {
                width = Math.max(width, line.width());
            }
            widths.merge(leaf(text.path()), width, Math::max);
        }
        return widths;
    }

    /** {@code "ContainerNode[0]/probe[0]/m12[0]"} -> {@code "m12"}. */
    private static String leaf(String path) {
        String last = path.substring(path.lastIndexOf('/') + 1);
        int bracket = last.indexOf('[');
        return bracket < 0 ? last : last.substring(0, bracket);
    }

    /**
     * The runs split at white space into words. A run that is not text (an emoji, an image)
     * stays with the word it touches. The layout may break at more places (between runs, between
     * CJK characters), and each piece of a code chip is measured with the chip's padding on both
     * sides; both make a widest word wider, never narrower, than the layout's narrowest line.
     */
    static List<List<InlineRun>> words(List<InlineRun> runs) {
        List<List<InlineRun>> out = new ArrayList<>();
        List<InlineRun> current = new ArrayList<>();
        for (InlineRun run : runs) {
            String text = run instanceof InlineTextRun t ? t.text()
                    : run instanceof InlineHighlightRun h ? h.text() : null;
            if (text == null) {
                current.add(run);
                continue;
            }
            int start = 0;
            for (int i = 0; i <= text.length(); i++) {
                boolean end = i == text.length();
                if (end || isBreak(text.charAt(i))) {
                    if (i > start) {
                        current.add(part(run, text.substring(start, i)));
                    }
                    if (!end && !current.isEmpty()) {
                        out.add(current);
                        current = new ArrayList<>();
                    }
                    start = i + 1;
                }
            }
        }
        if (!current.isEmpty()) {
            out.add(current);
        }
        return out;
    }

    /** White space the layout may break at; a no-break space ({@code U+00A0}) is not one. */
    private static boolean isBreak(char ch) {
        return Character.isWhitespace(ch);
    }

    private static InlineRun part(InlineRun run, String text) {
        if (run instanceof InlineTextRun t) {
            return new InlineTextRun(text, t.textStyle(), t.linkTarget());
        }
        InlineHighlightRun h = (InlineHighlightRun) run;
        return new InlineHighlightRun(text, h.textStyle(), h.background(), h.linkTarget());
    }
}
