package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.ListBuilder;
import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.dsl.SectionBuilder;
import com.demcha.compose.document.node.ListMarker;
import com.demcha.compose.document.node.ListMarkerRole;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentInsets;
import com.demcha.compose.document.style.DocumentStroke;
import com.demcha.compose.document.style.DocumentTextDecoration;
import com.demcha.compose.document.style.DocumentTextStyle;
import com.demcha.compose.document.style.ShapeOutline;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Renders ordered/unordered lists, including nesting, with a hanging indent.
 *
 * <p>Every item of one list has one text column: the widest marker of the list plus the
 * marker gap, in from the list's indent. Wrapped lines, and lines continued on the next page,
 * start at that column, and the blocks after an item's first paragraph (paragraphs, code,
 * quotes, tables, nested lists) are indented to it.</p>
 *
 * <p>In a document built for DOCX, a list is one engine list of rich items, which the DOCX
 * output writes as a Word list (a numbering definition, its start and one level per depth): the
 * item's first paragraph is the item's text, its later blocks are the item's blocks, and a
 * nested list that ends the item is its sub-items when it is an engine list itself and is shaped
 * as the other lists at its depth (otherwise it is one of the item's blocks, in its place). A
 * numbered item's marker is its number; a bulleted item's is a text bullet by depth
 * ({@code •}, {@code ◦}, {@code ▪}, then again), since a drawn bullet cannot be a Word list
 * marker; a task item's is the drawn box. A loose list spaces the blocks inside an item as it
 * spaces its items (the engine has one spacing for both). A list stays on the other route when
 * the engine list would change it: an item's first paragraph places a footnote's back-anchor
 * (an engine item has no anchor), a numbered list holds task items (the engine numbers only the
 * items that are not tasks), or a bulleted list mixes task and plain items (the engine gives
 * them two text columns).</p>
 *
 * <p>The PDF, the page images and the diagnostics check are built on the other route alone, so
 * they do not change: the engine list breaks pages differently (an item that does not fit
 * below a whole item moves to the next page whole, where the other route splits its lines).
 * The renderer knows the output from the render context, which takes it from the inline
 * renderer's typed-emoji choice: a context whose inline renderer keeps typed emoji as text
 * ({@link InlineRenderer#withTypedEmojiDrawn(boolean) withTypedEmojiDrawn(false)}) is taken
 * to build for DOCX. The composer sets that choice per output; a caller that builds its own
 * context for a PDF keeps typed emoji drawn.</p>
 *
 * <p>On the other route each item is a one-item hanging list whose gap after the marker is
 * widened by the difference between the widest marker and its own, so items 9 and 10, a bullet
 * and a checkbox, all start their text at the list's column; its later blocks are sections
 * indented to it. A nested list is routed on its own: a list that cannot be an engine list
 * leaves its parent's engine list in place, as one of the parent item's blocks, and a list that
 * can be one is one inside a parent that cannot.</p>
 */
public final class ListRenderer implements NodeRenderer<ListNode> {

    /** The levels a Word list has. */
    private static final int WORD_LEVELS = 9;

    /**
     * The text bullets of a Word list, by depth (0, 1, 2, then again), in the order of the drawn
     * bullets of the PDF (disc, ring, diamond). Only an engine list, built for DOCX alone, has
     * them.
     */
    static final List<String> WORD_BULLETS = List.of("\u2022", "\u25E6", "\u25AA");

    /** The blank gap between a marker and its item text, the same for every kind of marker. */
    private static final String MARKER_GAP = "  ";

    /** A task item's checkbox size, against the body size. */
    private static final double CHECKBOX = 0.92;
    /** The filled-disc bullet's size (depth 0, 3, …), against the body size. */
    private static final double DISC = 0.30;
    /** The hollow-ring bullet's size (depth 1, 4, …), against the body size. */
    private static final double RING = 0.36;
    /** The diamond bullet's size (depth 2, 5, …), against the body size. */
    private static final double DIAMOND = 0.42;

    /** Whether lists may take the engine-list route; always, outside tests. */
    private final boolean engineLists;

    /** The list renderer the built-in renderers register. */
    public ListRenderer() {
        this(true);
    }

    /**
     * A list renderer that, with {@code engineLists} off, renders every list on the one-item-list
     * route in every output, as before engine lists: the tests compare the outputs of the two
     * routes through it.
     */
    ListRenderer(boolean engineLists) {
        this.engineLists = engineLists;
    }

    @Override
    public void render(ListNode node, SectionBuilder host, RenderContext ctx) {
        renderAny(node, host, ctx, 0, ctx.styles().list().indent());
    }

    /** Renders one list on the route it can take, its markers {@code indent} points in. */
    private void renderAny(ListNode node, SectionBuilder host, RenderContext ctx, int depth, double indent) {
        if (engineLists && ctx.wordOutput() && isEngineList(node, ctx)) {
            renderEngineList(node, host, ctx, depth, indent);
        } else {
            renderList(node, host, ctx, depth, indent);
        }
    }

    /**
     * Whether this list is rendered as one engine list when the document is built for DOCX: a
     * list whose Word list keeps its links, numbers, task boxes and text column. Nested lists
     * are judged on their own.
     */
    private static boolean isEngineList(ListNode node, RenderContext ctx) {
        boolean tasks = false;
        boolean plain = false;
        for (ListItemNode item : node.items()) {
            if (item.isTask()) {
                tasks = true;
            } else {
                plain = true;
            }
            List<MarkdownNode> content = item.content();
            if (!content.isEmpty() && content.get(0) instanceof ParagraphNode first
                    && ctx.hasFreshFootnote(first.content())) {
                // the item's first paragraph places a footnote's back-anchor; an engine item has none.
                return false;
            }
        }
        if (node.ordered()) {
            // the engine numbers only the items that are not tasks.
            return !tasks;
        }
        // task and plain items mixed: the engine gives the boxes and the bullets two text columns.
        return !(tasks && plain);
    }

    // ------------------------------------------------------------------ one engine list

    /**
     * Renders a list as one engine list of rich items whose markers start {@code indent} points
     * in from the host's left edge.
     */
    private void renderEngineList(ListNode node, SectionBuilder host, RenderContext ctx, int depth, double indent) {
        DocumentTextStyle markerStyle = markerStyle(ctx);
        double gap = markerGap(markerStyle, ctx);
        double lineSpacing = ctx.styles().lineLeading(ctx.tokens().typography().bodySize());
        double interItemSpacing = node.loose() ? ctx.styles().blockSpacing() : ctx.styles().list().itemSpacing();
        host.addList(list -> {
            // The list's text style draws the numbers (in the marker colour) and sets the height
            // of a marker line with no text; the items' runs carry their own styles.
            list.hangingIndent(true)
                    .markerGap(gap)
                    .textStyle(markerStyle)
                    .lineSpacing(lineSpacing)
                    .itemSpacing(interItemSpacing)
                    .margin(new DocumentInsets(0, 0, 0, indent));
            fill(list, node, ctx, depth, indent, markerStyle, gap, joinedSubLists(node, ctx));
        });
    }

    /**
     * The nested lists that join {@code root}'s engine list as sub-items; every other nested list
     * is a block of its item, on its own route.
     *
     * <p>The DOCX output makes one Word level of each depth only when every group of items at it
     * has the same marker shape: numbered alike and from the same start, or bulleted alike
     * (otherwise the whole list is written as paragraphs). So a nested list joins only when it is
     * shaped as the first list that joined at its depth. Word has nine levels; a list deeper than
     * that in one engine list is a block too.</p>
     */
    private static Set<ListNode> joinedSubLists(ListNode root, RenderContext ctx) {
        Set<ListNode> joined = Collections.newSetFromMap(new IdentityHashMap<>());
        plan(root, 0, new HashMap<>(), joined, ctx);
        return joined;
    }

    private static void plan(ListNode node, int level, Map<Integer, List<Object>> shapes, Set<ListNode> joined,
                             RenderContext ctx) {
        if (level + 1 >= WORD_LEVELS) {
            return;
        }
        for (ListItemNode item : node.items()) {
            List<MarkdownNode> content = item.content();
            int lead = !content.isEmpty() && content.get(0) instanceof ParagraphNode ? 1 : 0;
            if (content.size() > lead && content.get(content.size() - 1) instanceof ListNode nested
                    && joins(node, nested, ctx)) {
                List<Object> shape = shape(nested);
                List<Object> first = shapes.putIfAbsent(level + 1, shape);
                if (first == null || first.equals(shape)) {
                    joined.add(nested);
                    plan(nested, level + 1, shapes, joined, ctx);
                }
            }
        }
    }

    /** What the groups of items at one Word level must have alike: numbered or not, and the start. */
    private static List<Object> shape(ListNode node) {
        return List.of(node.ordered(), node.ordered() ? node.startNumber() : 0);
    }

    /** The widest marker of a list, measured as {@link #measureMarkers} measures each one. */
    private static double widestMarker(ListNode node, int depth, DocumentTextStyle markerStyle, RenderContext ctx) {
        double[] markers = new double[node.items().size()];
        measureMarkers(node, depth, ordinals(node), markerStyle, ctx, markers);
        double widest = 0;
        for (double marker : markers) {
            widest = Math.max(widest, marker);
        }
        return widest;
    }

    /**
     * Adds the items of {@code node} to {@code list}, the level at {@code depth} whose markers
     * start {@code markerX} points in from the edge {@code ctx}'s width is measured from.
     */
    private void fill(ListBuilder list, ListNode node, RenderContext ctx, int depth, double markerX,
                      DocumentTextStyle markerStyle, double gap, Set<ListNode> joined) {
        if (node.ordered()) {
            list.numbered().start(node.startNumber());
        }
        double textIndent = markerX + widestMarker(node, depth, markerStyle, ctx) + gap;
        RenderContext childCtx = ctx.withAvailableWidth(ctx.availableWidth() - textIndent);
        for (ListItemNode item : node.items()) {
            List<MarkdownNode> content = item.content();
            int start = 0;
            RichText text = RichText.empty();
            if (!content.isEmpty() && content.get(0) instanceof ParagraphNode first) {
                ctx.inline().appendInto(text, first.content(), ctx.paragraphInline());
                start = 1;
            }
            int end = content.size();
            ListNode subItems = null;
            if (end > start && content.get(end - 1) instanceof ListNode nested && joined.contains(nested)) {
                subItems = nested;
                end--;
            }
            int from = start;
            int to = end;
            ListNode sub = subItems;
            list.item(spec -> {
                spec.rich(runs -> runs.append(text));
                if (item.isTask()) {
                    spec.marker(taskMarker(item, ctx));
                } else if (!node.ordered()) {
                    // a text bullet: a Word list marker is text, where the PDF draws a shape.
                    spec.marker(ListMarker.custom(WORD_BULLETS.get(depth % WORD_BULLETS.size())));
                }
                if (from < to) {
                    spec.blocks(blocks -> {
                        for (int i = from; i < to; i++) {
                            MarkdownNode child = content.get(i);
                            if (child instanceof ListNode nested) {
                                // A nested list that is not this list's sub-items (one followed by
                                // more blocks, or one that cannot join): its own route, in its
                                // place, its markers at the item's text column.
                                renderAny(nested, blocks, childCtx, depth + 1, 0);
                            } else {
                                childCtx.renderBlock(child, blocks);
                            }
                        }
                    });
                }
                if (sub != null) {
                    spec.subItems(level -> fill(level, sub, ctx, depth + 1, textIndent, markerStyle, gap, joined));
                }
            });
        }
    }

    /**
     * Whether a nested list that ends an item may be the item's sub-items, before the shape of
     * its level is compared ({@link #joinedSubLists}): it is an engine list itself and has the
     * same spacing as its parent (both tight; the engine spaces sub-items as the list), and
     * neither holds task items (the DOCX output writes task levels as a Word list of their own,
     * whose indents are the parent's, too narrow for the box).
     */
    private static boolean joins(ListNode parent, ListNode nested, RenderContext ctx) {
        return !parent.loose() && !nested.loose() && !hasTasks(parent) && !hasTasks(nested)
                && isEngineList(nested, ctx);
    }

    private static boolean hasTasks(ListNode node) {
        for (ListItemNode item : node.items()) {
            if (item.isTask()) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ one-item lists

    /**
     * Renders one list whose markers start {@code indent} points in from the host's left edge.
     * A nested list starts its markers at its parent item's text column.
     */
    private void renderList(ListNode node, SectionBuilder host, RenderContext ctx, int depth,
                            double indent) {
        MarkdownStyles.ListStyle style = ctx.styles().list();
        DocumentTextStyle markerStyle = markerStyle(ctx);
        List<ListItemNode> items = node.items();
        String[] ordinals = ordinals(node);
        double[] markers = new double[items.size()];
        double gap = measureMarkers(node, depth, ordinals, markerStyle, ctx, markers);
        double widest = 0;
        for (double marker : markers) {
            widest = Math.max(widest, marker);
        }
        double column = widest + gap;
        // A loose list (blank lines between items) gets the wider block spacing so its
        // items read as separate paragraphs; a tight list stays compact.
        double interItemSpacing = node.loose() ? ctx.styles().blockSpacing() : style.itemSpacing();
        host.addSection(listSection -> {
            listSection.spacing(interItemSpacing);
            for (int i = 0; i < items.size(); i++) {
                renderItem(items.get(i), listSection, ctx, node.ordered(), ordinals[i], markerStyle, depth,
                        indent, column - markers[i], column);
            }
        });
    }

    private static String[] ordinals(ListNode node) {
        String[] ordinals = new String[node.items().size()];
        for (int i = 0; i < ordinals.length; i++) {
            ordinals[i] = (node.startNumber() + i) + ".";
        }
        return ordinals;
    }

    private static DocumentTextStyle markerStyle(RenderContext ctx) {
        return DocumentTextStyle.builder()
                .fontName(ctx.tokens().typography().bodyFamily().resolve(false, false))
                .size(ctx.tokens().typography().bodySize())
                .color(ctx.styles().list().markerColor())
                .decoration(DocumentTextDecoration.DEFAULT)
                .build();
    }

    /**
     * Measures each item's marker into {@code markers} and returns the marker gap, in points.
     * Numbers and the gap are text in the marker style, measured as the tables measure their
     * cells; a bullet and a checkbox are drawings whose width is the size they are drawn at.
     */
    private static double measureMarkers(ListNode node, int depth, String[] ordinals,
                                         DocumentTextStyle markerStyle, RenderContext ctx, double[] markers) {
        List<ListItemNode> items = node.items();
        List<List<RichText>> columns = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            // Only numbers are measured as text; an empty cell measures as nothing.
            columns.add(List.of(node.ordered() ? RichText.empty().style(ordinals[i], markerStyle) : RichText.empty()));
        }
        // The gap is the width the two blanks add between two letters: blanks alone, or at the
        // end of a line, measure as nothing.
        columns.add(List.of(RichText.empty().style("a" + MARKER_GAP + "a", markerStyle)));
        columns.add(List.of(RichText.empty().style("aa", markerStyle)));
        double[] measured = ctx.measureColumns(columns).natural();
        double base = ctx.tokens().typography().bodySize();
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).isTask()) {
                markers[i] = base * CHECKBOX;
            } else if (node.ordered()) {
                markers[i] = measured[i];
            } else {
                markers[i] = base * bulletSize(depth);
            }
        }
        return measured[items.size()] - measured[items.size() + 1];
    }

    /** The marker gap alone, measured as {@link #measureMarkers} measures it. */
    private static double markerGap(DocumentTextStyle markerStyle, RenderContext ctx) {
        List<List<RichText>> columns = List.of(
                List.of(RichText.empty().style("a" + MARKER_GAP + "a", markerStyle)),
                List.of(RichText.empty().style("aa", markerStyle)));
        double[] measured = ctx.measureColumns(columns).natural();
        return measured[0] - measured[1];
    }

    private void renderItem(ListItemNode item, SectionBuilder listSection, RenderContext ctx,
                            boolean ordered, String orderedMarker, DocumentTextStyle markerStyle,
                            int depth, double indent, double markerGap, double column) {
        double lineSpacing = ctx.styles().lineLeading(ctx.tokens().typography().bodySize());
        // The list's own text style only sets the height of a marker line with no text; the
        // item's runs carry their own styles.
        DocumentTextStyle bodyStyle = markerStyle.withColor(ctx.tokens().colors().text());
        double textIndent = indent + column;
        List<MarkdownNode> content = item.content();
        // A list item renders its leading paragraph itself (bypassing ParagraphRenderer), so it
        // places the back-anchors of the footnotes that paragraph is the first to cite: the first
        // on the item, each other one on a bare section around it. Taken before the item's later
        // blocks render, as ParagraphRenderer would.
        List<String> backAnchors = !content.isEmpty() && content.get(0) instanceof ParagraphNode lead
                ? BuiltinRenderers.footnoteBackAnchors(lead.content(), ctx)
                : List.of();
        List<String> around = backAnchors.isEmpty() ? backAnchors : backAnchors.subList(1, backAnchors.size());
        BuiltinRenderers.nestInAnchors(listSection, around, host -> host.addSection(itemSec -> {
            itemSec.spacing(ctx.styles().list().itemSpacing());
            int start = 0;
            RichText text = RichText.empty();
            if (!content.isEmpty() && content.get(0) instanceof ParagraphNode first) {
                ctx.inline().appendInto(text, first.content(), ctx.paragraphInline());
                if (!backAnchors.isEmpty()) {
                    itemSec.anchor(backAnchors.get(0));
                }
                start = 1;
            }
            // The marker line: a one-item hanging list, so the paragraph's wrapped lines start at
            // its text. An item that starts with a block has a marker line with no text.
            itemSec.addList(list -> list
                    .hangingIndent(true)
                    .markerGap(markerGap)
                    .textStyle(bodyStyle)
                    .lineSpacing(lineSpacing)
                    .margin(new DocumentInsets(0, 0, 0, indent))
                    .marker(marker -> appendMarker(marker, item, ordered, orderedMarker, depth, markerStyle, ctx))
                    .addItem((RichText runs) -> runs.append(text)));
            RenderContext childCtx = ctx.withAvailableWidth(ctx.availableWidth() - textIndent);
            for (int i = start; i < content.size(); i++) {
                MarkdownNode child = content.get(i);
                if (child instanceof ListNode nested) {
                    // A nested list sets its own indent, measured from the same edge as this one,
                    // so it is added straight into the item section and keeps this context's width.
                    renderAny(nested, itemSec, ctx, depth + 1, textIndent);
                } else {
                    // A later block (paragraph, code block, quote, table, …) is indented to the
                    // item's text column, and gets the list's width less that indent so a table or
                    // a rule fits.
                    itemSec.addSection(contSec -> {
                        contSec.margin(new DocumentInsets(0, 0, 0, textIndent));
                        childCtx.renderBlock(child, contSec);
                    });
                }
            }
        }));
    }

    /**
     * Appends the item marker: a real inline checkbox for task-list items, the ordinal ("1.")
     * for ordered lists, or a depth-varying vector bullet (filled disc → ring → diamond) for
     * unordered lists. The gap after it is the list's, not part of the marker.
     */
    private static void appendMarker(RichText rich, ListItemNode item, boolean ordered,
                                     String orderedMarker, int depth, DocumentTextStyle markerStyle,
                                     RenderContext ctx) {
        double base = ctx.tokens().typography().bodySize();
        DocumentColor color = ctx.styles().list().markerColor();
        if (item.isTask()) {
            appendCheckbox(rich, Boolean.TRUE.equals(item.checked()), ctx);
        } else if (ordered) {
            rich.style(orderedMarker, markerStyle);
        } else if (depth % 3 == 1) {
            rich.dot(base * RING, color.withOpacity(0.0), new DocumentStroke(color, 0.9));
        } else if (depth % 3 == 2) {
            rich.diamond(base * DIAMOND, color);
        } else {
            rich.dot(base * DISC, color);
        }
    }

    /** A task item's checkbox, ticked or not, as both routes draw it. */
    private static void appendCheckbox(RichText rich, boolean checked, RenderContext ctx) {
        double base = ctx.tokens().typography().bodySize();
        DocumentColor color = ctx.styles().list().markerColor();
        DocumentColor accent = ctx.tokens().colors().accent();
        rich.checkbox(base * CHECKBOX, checked, ShapeOutline.CheckmarkStyle.HEAVY,
                checked ? accent : color, accent);
    }

    /** A task item's drawn checkbox, the one the other route draws, as an engine task marker. */
    private static ListMarker taskMarker(ListItemNode item, RenderContext ctx) {
        boolean checked = Boolean.TRUE.equals(item.checked());
        RichText box = RichText.empty();
        appendCheckbox(box, checked, ctx);
        return new ListMarker(checked ? "\u2611" : "\u2610", box.runs(), new ListMarkerRole.Checkbox(checked));
    }

    /** The size of the bullet at a nesting depth, against the body size. */
    private static double bulletSize(int depth) {
        return switch (depth % 3) {
            case 1 -> RING;
            case 2 -> DIAMOND;
            default -> DISC;
        };
    }
}
