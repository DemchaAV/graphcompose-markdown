package io.github.demchaav.markdown.composer;

import com.demcha.compose.document.layout.LayoutGraph;
import com.demcha.compose.document.layout.PlacedFragment;
import com.demcha.compose.document.layout.PlacedNode;
import com.demcha.compose.document.layout.payloads.ParagraphFragmentPayload;
import com.demcha.compose.document.layout.payloads.ParagraphLine;
import com.demcha.compose.document.layout.payloads.TableRowFragmentPayload;
import com.vladsch.flexmark.ast.Heading;
import com.vladsch.flexmark.ast.Paragraph;
import com.vladsch.flexmark.ext.footnotes.FootnoteBlock;
import com.vladsch.flexmark.ext.tables.TableBlock;
import com.vladsch.flexmark.ext.tables.TableBody;
import com.vladsch.flexmark.ext.tables.TableCell;
import com.vladsch.flexmark.ext.tables.TableHead;
import com.vladsch.flexmark.ext.tables.TableRow;
import com.vladsch.flexmark.util.ast.Node;
import io.github.demchaav.markdown.diagnostics.ClippedContent;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.AlertNode;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.model.TableNode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Supplier;

/**
 * Finds the content a page cuts off, from the layout the engine made: what the PDF and page
 * images draw past a page's bottom edge is not seen. It reads the placed fragments and measures
 * nothing itself.
 *
 * <p>A fragment's {@code y} is the distance of its bottom from the bottom edge of its page, so a
 * fragment below {@code -}{@link #EDGE_TOLERANCE} runs past the edge. A table row taller than a
 * page is the case met in Markdown: the engine places it whole on a page of its own, and the row,
 * its tallest cell's paragraph and any cell text centred below the edge all run past it. Their
 * fragments carry the table's path, so all that a page cuts of one table is one finding: a page
 * holds at most one cut row, the one that does not fit. A row whose text fits but whose bottom
 * padding runs past the edge is a finding too: its bottom border is cut. Anything else past the
 * edge is one finding per element and page.</p>
 *
 * <p>The line comes from the source. The tables of the layout, in the order of its nodes, are
 * taken for the document's tables in render order when there are as many of them and each has
 * its document table's columns; a custom renderer may lay tables out its own way, so otherwise
 * no line is given. A table's rows are its row fragments in page order, a header row drawn again
 * at the top of a later page counted once (its fragment carries the same row as the first); when
 * they are as many as the document's, header included, the cut row is named by its own line,
 * else by its table's.</p>
 */
final class ClippedRows {

    /**
     * How far past a page's bottom edge, in points, a fragment must reach to count as cut: 0.01 pt,
     * a few thousandths of a millimetre, far below anything a page shows. Positions are sums of
     * floating-point heights, so a fragment that ends exactly at the edge is not taken for a cut
     * because of the rounding of that sum.
     */
    static final double EDGE_TOLERANCE = 0.01;

    /** The longest excerpt kept, in code points. */
    static final int EXCERPT_LIMIT = 40;

    private static final String TABLE_SEGMENT = "TableNode[";

    private ClippedRows() {
    }

    /**
     * The tables of a document in render order: each one's rows (header included) and columns,
     * and its source lines when the source is known.
     */
    static final class Tables {

        static final Tables NONE = new Tables(new int[0], new int[0], null);

        /** Rows per table, the header included. */
        private final int[] rows;
        /** Columns per table. */
        private final int[] columns;
        /**
         * Per table, the line it starts on, then the line of each row, header first; {@code null}
         * when the source is not known.
         */
        private final int[][] lines;

        private Tables(int[] rows, int[] columns, int[][] lines) {
            this.rows = rows;
            this.columns = columns;
            this.lines = lines;
        }

        /**
         * The tables of {@code document}, with their lines when {@code source} is given and holds
         * the same tables. The source's tables are those its trees render, in the order the
         * model renders them, as {@link FlexmarkAstMapper} maps them: a table without a header
         * row is shown as its source, not as a table.
         */
        static Tables of(MarkdownDocument document, SourceTrees source, FlexmarkAstMapper mapper) {
            List<TableNode> model = new ArrayList<>();
            modelTables(document.blocks(), model);
            if (model.isEmpty()) {
                return NONE;
            }
            int[] rows = new int[model.size()];
            int[] columns = new int[model.size()];
            for (int i = 0; i < model.size(); i++) {
                rows[i] = 1 + model.get(i).bodyRows().size();
                columns[i] = model.get(i).columnCount();
            }
            int[][] lines = source == null ? null : sourceLines(source, mapper, rows);
            return new Tables(rows, columns, lines);
        }

        /**
         * The tables of {@code document} as {@link #of} gives them, found only when asked for: a
         * document none of whose pages cuts anything never reads its source's tables (which may
         * take a parse of the whole text, for the footnote definitions). It keeps the source only
         * when the document has a table.
         */
        static Supplier<Tables> later(MarkdownDocument document, SourceTrees source, FlexmarkAstMapper mapper) {
            List<TableNode> model = new ArrayList<>();
            modelTables(document.blocks(), model);
            if (model.isEmpty()) {
                return () -> NONE;
            }
            return () -> of(document, source, mapper);
        }

        private int count() {
            return rows.length;
        }

        private static void modelTables(List<MarkdownNode> blocks, List<TableNode> out) {
            for (MarkdownNode block : blocks) {
                if (block instanceof TableNode table) {
                    out.add(table);
                } else if (block instanceof QuoteNode quote) {
                    modelTables(quote.content(), out);
                } else if (block instanceof AlertNode alert) {
                    modelTables(alert.content(), out);
                } else if (block instanceof CustomBlockNode custom) {
                    modelTables(custom.content(), out);
                } else if (block instanceof ListNode list) {
                    for (ListItemNode item : list.items()) {
                        modelTables(item.content(), out);
                    }
                } else if (block instanceof FootnotesNode footnotes) {
                    for (FootnoteDefinitionNode definition : footnotes.definitions()) {
                        modelTables(definition.content(), out);
                    }
                }
            }
        }

        /** The lines of the source's tables, or {@code null} when they are not the model's. */
        private static int[][] sourceLines(SourceTrees source, FlexmarkAstMapper mapper, int[] modelRows) {
            List<TableBlock> found = new ArrayList<>();
            for (com.vladsch.flexmark.util.ast.Document segment : source.segments()) {
                sourceTables(segment, found);
            }
            for (FootnoteBlock definition : source.footnotes(mapper)) {
                sourceTables(definition, found);
            }
            if (found.size() != modelRows.length) {
                return null;
            }
            int[][] lines = new int[found.size()][];
            for (int t = 0; t < found.size(); t++) {
                List<TableRow> rows = new ArrayList<>();
                TableBlock table = found.get(t);
                for (Node section = table.getFirstChild(); section != null; section = section.getNext()) {
                    if (section instanceof TableHead head) {
                        rows.add(0, firstRow(head));
                    } else if (section instanceof TableBody body) {
                        for (Node row = body.getFirstChild(); row != null; row = row.getNext()) {
                            if (row instanceof TableRow tableRow) {
                                rows.add(tableRow);
                            }
                        }
                    }
                }
                if (rows.size() != modelRows[t]) {
                    return null;
                }
                int[] tableLines = new int[1 + rows.size()];
                tableLines[0] = source.line(table);
                for (int r = 0; r < rows.size(); r++) {
                    tableLines[1 + r] = source.line(rows.get(r));
                }
                lines[t] = tableLines;
            }
            return lines;
        }

        /** The tables under {@code node} that the mapper maps to a table, in document order. */
        private static void sourceTables(Node node, List<TableBlock> out) {
            for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
                if (child instanceof TableBlock table) {
                    if (hasHeader(table)) {
                        out.add(table);
                    }
                } else if (child instanceof FootnoteBlock || child instanceof Paragraph
                        || child instanceof Heading) {
                    continue; // a definition is rendered at the end, by its number; text holds no table
                } else if (child.hasChildren()) {
                    sourceTables(child, out);
                }
            }
        }

        /** Whether the mapper keeps this table: its header row has a cell. */
        private static boolean hasHeader(TableBlock table) {
            for (Node section = table.getFirstChild(); section != null; section = section.getNext()) {
                if (section instanceof TableHead head) {
                    TableRow row = firstRow(head);
                    if (row != null) {
                        for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext()) {
                            if (cell instanceof TableCell) {
                                return true;
                            }
                        }
                    }
                }
            }
            return false;
        }

        private static TableRow firstRow(Node section) {
            for (Node child = section.getFirstChild(); child != null; child = child.getNext()) {
                if (child instanceof TableRow row) {
                    return row;
                }
            }
            return null;
        }
    }

    /**
     * The content past the bottom edge of a page, one finding per cut table row and per other
     * element and page, in page order.
     *
     * @param graph  the engine's layout of the document
     * @param tables the document's tables, which name the lines
     * @return the findings; empty when nothing is cut
     */
    static List<ClippedContent> find(LayoutGraph graph, Tables tables) {
        return find(graph, () -> tables);
    }

    /**
     * As {@link #find(LayoutGraph, Tables)}, asking for the document's tables only when something
     * is cut.
     *
     * @param graph  the engine's layout of the document
     * @param tablesLater gives the document's tables, which name the lines
     * @return the findings; empty when nothing is cut
     */
    static List<ClippedContent> find(LayoutGraph graph, Supplier<Tables> tablesLater) {
        Map<String, List<PlacedFragment>> cut = new LinkedHashMap<>();
        for (PlacedFragment fragment : graph.fragments()) {
            if (fragment.y() < -EDGE_TOLERANCE) {
                cut.computeIfAbsent(fragment.pageIndex() + "\n" + owner(fragment.path()), k -> new ArrayList<>())
                        .add(fragment);
            }
        }
        if (cut.isEmpty()) {
            return List.of();
        }
        Tables tables = tablesLater.get();
        Map<String, List<PlacedFragment>> rows = laidOutRows(graph);
        List<String> order = tableOrder(graph, rows);
        boolean tablesMatch = tables.lines != null && matches(order, rows, tables);
        List<ClippedContent> found = new ArrayList<>();
        for (List<PlacedFragment> group : cut.values()) {
            PlacedFragment first = group.get(0);
            String owner = owner(first.path());
            OptionalInt line = OptionalInt.empty();
            if (tablesMatch && rows.containsKey(owner)) {
                int t = order.indexOf(owner);
                List<PlacedFragment> tableRows = rows.get(owner);
                int row = tableRows.size() == tables.rows[t] ? cutRow(tableRows, first.pageIndex()) : -1;
                line = OptionalInt.of(row >= 0 ? tables.lines[t][1 + row] : tables.lines[t][0]);
            }
            found.add(new ClippedContent(first.pageIndex() + 1, line, excerpt(group)));
        }
        found.sort(Comparator.comparingInt(ClippedContent::page));
        return List.copyOf(found);
    }

    /** The path of the innermost table a fragment belongs to, else the fragment's own path. */
    private static String owner(String path) {
        int at = path.lastIndexOf(TABLE_SEGMENT);
        if (at < 0) {
            return path;
        }
        int end = path.indexOf(']', at);
        return end < 0 ? path : path.substring(0, end + 1);
    }

    /**
     * Each table of the layout, by its path, with one fragment per row in page order: a row drawn
     * again on a later page (the header) carries the same row as its first fragment, and counts
     * once, as its first fragment.
     */
    private static Map<String, List<PlacedFragment>> laidOutRows(LayoutGraph graph) {
        Map<String, List<PlacedFragment>> fragments = new HashMap<>();
        for (PlacedFragment fragment : graph.fragments()) {
            if (fragment.payload() instanceof TableRowFragmentPayload) {
                fragments.computeIfAbsent(fragment.path(), k -> new ArrayList<>()).add(fragment);
            }
        }
        Map<String, List<PlacedFragment>> rows = new HashMap<>();
        for (Map.Entry<String, List<PlacedFragment>> table : fragments.entrySet()) {
            List<PlacedFragment> inPageOrder = new ArrayList<>(table.getValue());
            inPageOrder.sort(Comparator.comparingInt(PlacedFragment::pageIndex)
                    .thenComparing(Comparator.comparingDouble(PlacedFragment::y).reversed()));
            // Rows compare by their payload: the engine names each cell after its row's index in
            // the table, so two rows' payloads differ and a repeated header's equals the first.
            // Should that change, the count stops matching and the line falls back to the table's.
            Map<Object, PlacedFragment> distinct = new LinkedHashMap<>();
            for (PlacedFragment fragment : inPageOrder) {
                distinct.putIfAbsent(fragment.payload(), fragment);
            }
            rows.put(table.getKey(), new ArrayList<>(distinct.values()));
        }
        return rows;
    }

    /** The tables of the layout in document order: the order of the layout's nodes. */
    private static List<String> tableOrder(LayoutGraph graph, Map<String, List<PlacedFragment>> rows) {
        LinkedHashSet<String> order = new LinkedHashSet<>();
        for (PlacedNode node : graph.nodes()) {
            if (rows.containsKey(node.path())) {
                order.add(node.path());
            }
        }
        return new ArrayList<>(order);
    }

    /**
     * Whether the layout's tables are the document's, table by table: as many, each with the
     * document table's columns.
     */
    private static boolean matches(List<String> order, Map<String, List<PlacedFragment>> rows, Tables tables) {
        if (order.size() != rows.size() || order.size() != tables.count()) {
            return false;
        }
        for (int t = 0; t < order.size(); t++) {
            for (PlacedFragment row : rows.get(order.get(t))) {
                if (((TableRowFragmentPayload) row.payload()).cells().size() != tables.columns[t]) {
                    return false;
                }
            }
        }
        return true;
    }

    /** The index among {@code rows} of the row a page cuts: the lowest row on that page, or -1. */
    private static int cutRow(List<PlacedFragment> rows, int pageIndex) {
        int lowest = -1;
        for (int r = 0; r < rows.size(); r++) {
            PlacedFragment row = rows.get(r);
            if (row.pageIndex() == pageIndex && (lowest < 0 || row.y() < rows.get(lowest).y())) {
                lowest = r;
            }
        }
        return lowest;
    }

    /** The first words of the group's first paragraph that holds text; empty when none does. */
    private static String excerpt(List<PlacedFragment> group) {
        for (PlacedFragment fragment : group) {
            if (fragment.payload() instanceof ParagraphFragmentPayload paragraph) {
                StringBuilder text = new StringBuilder();
                for (ParagraphLine line : paragraph.lines()) {
                    text.append(line.text()).append(' ');
                    if (text.length() > 4 * EXCERPT_LIMIT) {
                        break;
                    }
                }
                String words = firstWords(text.toString());
                if (!words.isEmpty()) {
                    return words;
                }
            }
        }
        return "";
    }

    /** The text's whitespace made single spaces, cut to the last whole word within the limit. */
    static String firstWords(String text) {
        String flat = text.replaceAll("[\\s\\u00A0\\u202F]+", " ").strip();
        if (flat.codePointCount(0, flat.length()) <= EXCERPT_LIMIT) {
            return flat;
        }
        int end = flat.offsetByCodePoints(0, EXCERPT_LIMIT);
        String cut = flat.substring(0, end);
        if (flat.charAt(end) == ' ') {
            return cut; // the limit falls between two words
        }
        int space = cut.lastIndexOf(' ');
        return space > 0 ? cut.substring(0, space) : cut;
    }
}
