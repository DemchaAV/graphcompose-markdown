package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.dsl.SectionBuilder;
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
import java.util.List;

/**
 * Renders ordered/unordered lists, including nesting, with a hanging indent.
 *
 * <p>Every item of one list has one text column: the widest marker of the list plus the
 * marker gap, in from the list's indent. The item's first paragraph is a one-item hanging list
 * whose gap after the marker is widened by the difference between the widest marker and its
 * own, so items 9 and 10, a bullet and a checkbox, all start their text at that column, and
 * the lines the first paragraph wraps onto, or continues on the next page, start there too.
 * The blocks after it (paragraphs, code, quotes, tables, nested lists) are indented to the
 * same column.</p>
 */
public final class ListRenderer implements NodeRenderer<ListNode> {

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

    @Override
    public void render(ListNode node, SectionBuilder host, RenderContext ctx) {
        renderList(node, host, ctx, 0, ctx.styles().list().indent());
    }

    /**
     * Renders one list whose markers start {@code indent} points in from the host's left edge.
     * A nested list starts its markers at its parent item's text column.
     */
    private static void renderList(ListNode node, SectionBuilder host, RenderContext ctx, int depth,
                                   double indent) {
        MarkdownStyles.ListStyle style = ctx.styles().list();
        DocumentTextStyle markerStyle = DocumentTextStyle.builder()
                .fontName(ctx.tokens().typography().bodyFamily().resolve(false, false))
                .size(ctx.tokens().typography().bodySize())
                .color(style.markerColor())
                .decoration(DocumentTextDecoration.DEFAULT)
                .build();
        List<ListItemNode> items = node.items();
        String[] ordinals = new String[items.size()];
        for (int i = 0; i < items.size(); i++) {
            ordinals[i] = (node.startNumber() + i) + ".";
        }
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
        double[] measured = TableColumnWidths.measure(columns, ctx.fontFamilies()).natural();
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

    private static void renderItem(ListItemNode item, SectionBuilder listSection, RenderContext ctx,
                                   boolean ordered, String orderedMarker, DocumentTextStyle markerStyle,
                                   int depth, double indent, double markerGap, double column) {
        double lineSpacing = ctx.styles().lineLeading(ctx.tokens().typography().bodySize());
        // The list's own text style only sets the height of a marker line with no text; the
        // item's runs carry their own styles.
        DocumentTextStyle bodyStyle = markerStyle.withColor(ctx.tokens().colors().text());
        double textIndent = indent + column;
        listSection.addSection(itemSec -> {
            itemSec.spacing(ctx.styles().list().itemSpacing());
            List<MarkdownNode> content = item.content();
            int start = 0;
            RichText text = RichText.empty();
            if (!content.isEmpty() && content.get(0) instanceof ParagraphNode first) {
                ctx.inline().appendInto(text, first.content(), ctx.paragraphInline());
                // A list item renders its leading paragraph itself (bypassing ParagraphRenderer),
                // so place the footnote back-anchor here too — otherwise a footnote first cited in
                // a list item would have a forward link but a dead back-link.
                String backAnchor = ctx.footnoteBackAnchor(first.content());
                if (backAnchor != null) {
                    itemSec.anchor(backAnchor);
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
                    renderList(nested, itemSec, ctx, depth + 1, textIndent);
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
        });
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
            boolean checked = Boolean.TRUE.equals(item.checked());
            DocumentColor accent = ctx.tokens().colors().accent();
            rich.checkbox(base * CHECKBOX, checked, ShapeOutline.CheckmarkStyle.HEAVY,
                    checked ? accent : color, accent);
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

    /** The size of the bullet at a nesting depth, against the body size. */
    private static double bulletSize(int depth) {
        return switch (depth % 3) {
            case 1 -> RING;
            case 2 -> DIAMOND;
            default -> DISC;
        };
    }
}
