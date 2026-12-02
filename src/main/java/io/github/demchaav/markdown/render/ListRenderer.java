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
import io.github.demchaav.markdown.theme.style.InlineStyle;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;

import java.util.List;

/** Renders ordered/unordered lists, including nesting, as indented marker lines. */
public final class ListRenderer implements NodeRenderer<ListNode> {

    /** The blank gap between a marker and its item text, the same for every kind of marker. */
    private static final String MARKER_GAP = "  ";

    @Override
    public void render(ListNode node, SectionBuilder host, RenderContext ctx) {
        renderList(node, host, ctx, 0);
    }

    private static void renderList(ListNode node, SectionBuilder host, RenderContext ctx, int depth) {
        MarkdownStyles.ListStyle style = ctx.styles().list();
        double indent = style.indent() * (depth + 1);
        DocumentTextStyle markerStyle = DocumentTextStyle.builder()
                .fontName(ctx.tokens().typography().bodyFamily().resolve(false, false))
                .size(ctx.tokens().typography().bodySize())
                .color(style.markerColor())
                .decoration(DocumentTextDecoration.DEFAULT)
                .build();
        // A loose list (blank lines between items) gets the wider block spacing so its
        // items read as separate paragraphs; a tight list stays compact.
        double interItemSpacing = node.loose() ? ctx.styles().blockSpacing() : style.itemSpacing();
        host.addSection(listSection -> {
            listSection.spacing(interItemSpacing);
            int number = node.startNumber();
            for (ListItemNode item : node.items()) {
                String orderedMarker = number + ".";
                renderItem(item, listSection, ctx, node.ordered(), orderedMarker, markerStyle, indent, depth);
                number++;
            }
        });
    }

    private static void renderItem(ListItemNode item, SectionBuilder listSection, RenderContext ctx,
                                   boolean ordered, String orderedMarker, DocumentTextStyle markerStyle,
                                   double indent, int depth) {
        double lineSpacing = ctx.styles().lineLeading(ctx.tokens().typography().bodySize());
        DocumentInsets itemMargin = new DocumentInsets(0, 0, 0, indent);
        listSection.addSection(itemSec -> {
            itemSec.spacing(ctx.styles().list().itemSpacing());
            List<MarkdownNode> content = item.content();
            int start = 0;
            if (!content.isEmpty() && content.get(0) instanceof ParagraphNode first) {
                InlineStyle base = ctx.paragraphInline();
                RichText rich = RichText.empty();
                prependMarker(rich, item, ordered, orderedMarker, depth, markerStyle, ctx);
                ctx.inline().appendInto(rich, first.content(), base);
                // A list item renders its leading paragraph inline (bypassing ParagraphRenderer),
                // so place the footnote back-anchor here too — otherwise a footnote first cited in
                // a list item would have a forward link but a dead back-link.
                String backAnchor = ctx.footnoteBackAnchor(first.content());
                itemSec.addParagraph(p -> {
                    p.rich(rich).margin(itemMargin).lineSpacing(lineSpacing);
                    if (backAnchor != null) {
                        p.anchor(backAnchor);
                    }
                });
                start = 1;
            } else {
                RichText rich = RichText.empty();
                prependMarker(rich, item, ordered, orderedMarker, depth, markerStyle, ctx);
                itemSec.addParagraph(p -> p.rich(rich).margin(itemMargin));
            }
            RenderContext childCtx = ctx.withAvailableWidth(ctx.availableWidth() - indent);
            for (int i = start; i < content.size(); i++) {
                MarkdownNode child = content.get(i);
                if (child instanceof ListNode nested) {
                    // A nested list computes its own absolute indent from depth, so it is added
                    // straight into the item section (wrapping it would double-indent it). For the
                    // same reason it keeps this context's width: its blocks subtract the whole
                    // absolute indent once.
                    renderList(nested, itemSec, ctx, depth + 1);
                } else {
                    // A continuation block (second paragraph, code block, quote, …) bypasses the
                    // marker paragraph's margin, so wrap it in a section carrying the item's left
                    // indent — otherwise it renders flush against the page margin, left of the marker.
                    // The block gets the list's width less that indent, so a table or a rule fits.
                    itemSec.addSection(contSec -> {
                        contSec.margin(new DocumentInsets(0, 0, 0, indent));
                        childCtx.renderBlock(child, contSec);
                    });
                }
            }
        });
    }

    /**
     * Prepends the item marker: a real inline checkbox for task-list items, the
     * ordinal ("1.") for ordered lists, or a depth-varying vector bullet
     * (filled disc → ring → diamond) for unordered lists. The gap after every kind of
     * marker is set in the marker's style: an unstyled run takes the engine's default
     * font, which is larger than the body, and would make bulleted and task items
     * taller than numbered ones.
     */
    private static void prependMarker(RichText rich, ListItemNode item, boolean ordered,
                                      String orderedMarker, int depth, DocumentTextStyle markerStyle,
                                      RenderContext ctx) {
        if (item.isTask()) {
            boolean checked = Boolean.TRUE.equals(item.checked());
            double size = ctx.tokens().typography().bodySize() * 0.92;
            DocumentColor accent = ctx.tokens().colors().accent();
            DocumentColor box = checked ? accent : ctx.styles().list().markerColor();
            rich.checkbox(size, checked, ShapeOutline.CheckmarkStyle.HEAVY, box, accent);
            rich.style(MARKER_GAP, markerStyle);
        } else if (ordered) {
            rich.style(orderedMarker + MARKER_GAP, markerStyle);
        } else {
            appendBullet(rich, depth, ctx);
            rich.style(MARKER_GAP, markerStyle);
        }
    }

    /** Appends a small vector bullet whose shape cycles with nesting depth. */
    private static void appendBullet(RichText rich, int depth, RenderContext ctx) {
        DocumentColor color = ctx.styles().list().markerColor();
        double base = ctx.tokens().typography().bodySize();
        int kind = depth % 3;
        if (kind == 1) {
            // hollow ring
            rich.dot(base * 0.36, color.withOpacity(0.0), new DocumentStroke(color, 0.9));
        } else if (kind == 2) {
            // diamond
            rich.diamond(base * 0.42, color);
        } else {
            // filled disc
            rich.dot(base * 0.30, color);
        }
    }
}
