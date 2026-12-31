package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.dsl.SectionBuilder;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentInsets;
import com.demcha.compose.document.style.DocumentTextDecoration;
import com.demcha.compose.document.style.DocumentTextStyle;
import io.github.demchaav.markdown.model.AlertNode;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.model.TableNode;
import io.github.demchaav.markdown.model.inline.EmphasisRun;
import io.github.demchaav.markdown.model.inline.FootnoteRefRun;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.LinkRun;
import io.github.demchaav.markdown.model.inline.StrikethroughRun;
import io.github.demchaav.markdown.model.inline.StrongRun;
import io.github.demchaav.markdown.theme.style.InlineStyle;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Renders the document-end "Notes" section: a divider, a title, and the numbered definitions.
 * Each note declares its {@code fn-N} anchor (the body citation jumps here) and its marker
 * links back to the citation's {@code fnref-N} anchor, making footnotes bidirectional. A note
 * whose anchor no citation placed shows its marker as plain text.
 */
public final class FootnotesRenderer implements NodeRenderer<FootnotesNode> {

    @Override
    public void render(FootnotesNode node, SectionBuilder host, RenderContext ctx) {
        if (node.definitions().isEmpty()) {
            return;
        }
        MarkdownStyles.RuleStyle rule = ctx.styles().rule();
        double bodySize = ctx.tokens().typography().bodySize();
        // Footnote text renders at 0.92x body size, so leading is relative to that, not full body.
        double lineSpacing = ctx.styles().lineLeading(bodySize * 0.92);
        DocumentColor noteColor = ctx.tokens().colors().muted();
        DocumentColor accent = ctx.tokens().colors().link();

        InlineStyle base = ctx.styles().paragraphInline();
        InlineStyle noteInline = new InlineStyle(base.family(), bodySize * 0.92, noteColor, false, false,
                base.codeFamily(), base.codeSize() * 0.92, base.codeColor(), base.codeBackground(),
                base.linkColor(), base.underlineLinks());
        DocumentTextStyle markerStyle = DocumentTextStyle.builder()
                .fontName(base.family().resolve(false, false)).size(bodySize * 0.92).color(accent)
                .decoration(DocumentTextDecoration.DEFAULT).build();
        DocumentTextStyle titleStyle = DocumentTextStyle.builder()
                .fontName(ctx.tokens().typography().headingFamily().resolve(false, false))
                .size(bodySize * 1.05).color(ctx.tokens().colors().heading())
                .decoration(DocumentTextDecoration.BOLD).build();
        double gap = ctx.styles().blockSpacing();
        // the own style of a note's first paragraph (see BuiltinRenderers.ownStyle): the DOCX mark
        // after a note ending in inline code takes it; its later blocks render as body blocks
        DocumentTextStyle own = BuiltinRenderers.ownStyle(base.family());
        Set<Integer> citedInOtherNotes = citedInOtherNotes(node);

        host.addSection(notes -> {
            notes.spacing(ctx.tokens().spacing().listItemSpacing());
            notes.margin(new DocumentInsets(gap, 0, 0, 0));
            notes.addLine(line -> line.horizontal(rule.width()).color(rule.color()).thickness(rule.thickness()));
            notes.addParagraph(p -> p.text("Notes").textStyle(titleStyle));
            for (FootnoteDefinitionNode definition : node.definitions()) {
                int number = definition.number();
                String noteAnchor = "fn-" + number;       // where the body citation jumps to
                notes.addSection(item -> {
                    item.spacing(2);
                    List<MarkdownNode> content = definition.content();
                    int start = 0;
                    if (!content.isEmpty() && content.get(0) instanceof ParagraphNode first) {
                        RichText rich = RichText.empty();
                        appendMarker(rich, number, markerStyle, ctx, citedInOtherNotes);
                        rich.style("  ", markerStyle);
                        ctx.inline().appendInto(rich, first.content(), noteInline);
                        // The note's first paragraph is built here, not by ParagraphRenderer, so it
                        // places the back-anchors of the notes it is the first to cite itself, on
                        // bare sections around it: the paragraph's own anchor is the note's.
                        List<String> cited = BuiltinRenderers.footnoteBackAnchors(first.content(), ctx);
                        BuiltinRenderers.nestInAnchors(item, cited, in -> in.addParagraph(p -> p.rich(rich)
                                .textStyle(own).lineSpacing(lineSpacing).anchor(noteAnchor)));
                        start = 1;
                    } else {
                        RichText rich = RichText.empty();
                        appendMarker(rich, number, markerStyle, ctx, citedInOtherNotes);
                        item.addParagraph(p -> p.rich(rich).anchor(noteAnchor));
                    }
                    RenderContext childCtx = ctx.withTextColor(noteColor);
                    for (int i = start; i < content.size(); i++) {
                        childCtx.renderBlock(content.get(i), item);
                    }
                });
            }
        });
    }

    /**
     * Appends a note's {@code [N]} marker: a link back to the citation's {@code fnref-N} anchor
     * when a citation placed it, or when another note's text cites it (that note places the anchor
     * as it renders, which may be after this one; this assumes the block that cites it inside that
     * note asks for its anchors, as every built-in renderer does), else the same text with no
     * link. A note cited
     * only where no anchor is placed (an image's alt text, a custom renderer that places none)
     * would otherwise link to an anchor that does not exist: a link the PDF drops and a DOCX
     * hyperlink to a missing bookmark. A note's own text does not count, so a note citing only
     * itself does not link to itself.
     */
    private static void appendMarker(RichText rich, int number, DocumentTextStyle style, RenderContext ctx,
                                     Set<Integer> citedInOtherNotes) {
        String marker = "[" + number + "]";
        if (ctx.footnoteBackAnchorPlaced(number) || citedInOtherNotes.contains(number)) {
            rich.linkTo(marker, style, "fnref-" + number);
        } else {
            rich.style(marker, style);
        }
    }

    /**
     * The numbers of the notes that some note's text cites, a note's citations of itself left out:
     * every block of every note, through the containers the renderers recurse into and the inline
     * runs a citation can sit in, as {@code RenderState} reads a block's citations.
     */
    private static Set<Integer> citedInOtherNotes(FootnotesNode node) {
        Set<Integer> out = new HashSet<>();
        for (FootnoteDefinitionNode definition : node.definitions()) {
            Set<Integer> cited = new HashSet<>();
            citedIn(definition.content(), cited);
            cited.remove(definition.number());
            out.addAll(cited);
        }
        return out;
    }

    private static void citedIn(List<MarkdownNode> blocks, Set<Integer> out) {
        for (MarkdownNode block : blocks) {
            if (block instanceof ParagraphNode paragraph) {
                citedInRuns(paragraph.content(), out);
            } else if (block instanceof HeadingNode heading) {
                citedInRuns(heading.content(), out);
            } else if (block instanceof QuoteNode quote) {
                citedIn(quote.content(), out);
            } else if (block instanceof AlertNode alert) {
                citedIn(alert.content(), out);
            } else if (block instanceof CustomBlockNode custom) {
                citedIn(custom.content(), out);
            } else if (block instanceof ListNode list) {
                for (ListItemNode item : list.items()) {
                    citedIn(item.content(), out);
                }
            } else if (block instanceof TableNode table) {
                table.header().forEach(cell -> citedInRuns(cell.content(), out));
                table.bodyRows().forEach(row -> row.forEach(cell -> citedInRuns(cell.content(), out)));
            }
        }
    }

    private static void citedInRuns(List<InlineNode> runs, Set<Integer> out) {
        for (InlineNode run : runs) {
            if (run instanceof FootnoteRefRun ref) {
                out.add(ref.number());
            } else if (run instanceof StrongRun strong) {
                citedInRuns(strong.children(), out);
            } else if (run instanceof EmphasisRun emphasis) {
                citedInRuns(emphasis.children(), out);
            } else if (run instanceof StrikethroughRun strike) {
                citedInRuns(strike.children(), out);
            } else if (run instanceof LinkRun link) {
                citedInRuns(link.children(), out);
            }
        }
    }
}
