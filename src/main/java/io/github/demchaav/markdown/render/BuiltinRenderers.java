package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.ParagraphBuilder;
import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.dsl.SectionBuilder;
import com.demcha.compose.document.node.DocumentBookmarkOptions;
import com.demcha.compose.document.node.TextDirection;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentCornerRadius;
import com.demcha.compose.document.style.DocumentInsets;
import com.demcha.compose.document.style.DocumentTextDecoration;
import com.demcha.compose.document.style.DocumentTextStyle;
import io.github.demchaav.markdown.extension.CodeToken;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.model.AlertNode;
import io.github.demchaav.markdown.model.AlertType;
import io.github.demchaav.markdown.model.CodeBlockNode;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.FrontMatterNode;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.ImageNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.UnsupportedBlockNode;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.model.TableNode;
import io.github.demchaav.markdown.model.ThematicBreakNode;
import io.github.demchaav.markdown.model.TocNode;
import io.github.demchaav.markdown.theme.RendererRegistry;
import io.github.demchaav.markdown.theme.style.InlineStyle;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;
import io.github.demchaav.markdown.theme.tokens.AlertColors;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.PageTokens;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * The default {@link NodeRenderer} registration plus the smaller built-in renderers.
 * The larger ones live in their own files in this package — {@link ListRenderer},
 * {@link TableRenderer}, {@link FootnotesRenderer} and {@link TocRenderer}.
 *
 * <p>Each renderer adds exactly one child to the host section so the host's
 * uniform block spacing applies cleanly between blocks. Panels (code blocks,
 * callouts) and accented asides (blockquotes) are nested sections that grow with
 * their content, so they paginate correctly.</p>
 */
public final class BuiltinRenderers {

    private BuiltinRenderers() {
    }

    /**
     * Registers the default renderers for all built-in node types.
     *
     * @param registry the registry to populate
     */
    public static void registerDefaults(RendererRegistry registry) {
        registry.register(HeadingNode.class, new HeadingRenderer());
        registry.register(ParagraphNode.class, new ParagraphRenderer());
        registry.register(ListNode.class, new ListRenderer());
        registry.register(CodeBlockNode.class, new CodeBlockRenderer());
        registry.register(QuoteNode.class, new QuoteRenderer());
        registry.register(ThematicBreakNode.class, new ThematicBreakRenderer());
        registry.register(ImageNode.class, new ImageRenderer());
        registry.register(TableNode.class, new TableRenderer());
        registry.register(CustomBlockNode.class, new CustomBlockDispatchRenderer());
        registry.register(FootnotesNode.class, new FootnotesRenderer());
        registry.register(UnsupportedBlockNode.class, new UnsupportedBlockRenderer());
        registry.register(AlertNode.class, new AlertRenderer());
        registry.register(FrontMatterNode.class, new FrontMatterRenderer());
        registry.register(TocNode.class, new TocRenderer());
    }

    /**
     * The style a paragraph built from rich text carries as its own: the engine's default
     * style with the regular face of {@code family}. The engine falls back to a paragraph's
     * own style wherever no run gives one — the DOCX paragraph mark after inline code, a run
     * appended without a style — and, left unset, that style names Helvetica whatever fonts
     * the theme uses. Only the font follows the theme; size and colour stay the engine's, so
     * with the default theme's Helvetica this is the engine's default style itself.
     *
     * @param family the font family of the paragraph's text
     * @return the paragraph's own text style
     */
    static DocumentTextStyle ownStyle(FontFamily family) {
        return DocumentTextStyle.builder().fontName(family.resolve(false, false)).build();
    }

    /**
     * The back-anchors ({@code fnref-N}) of every footnote that {@code content} is the first to
     * cite, in the order it cites them, each marked placed: {@link RenderContext#footnoteBackAnchor}
     * asked until it has none left. A block that places them all gives every note it cites first a
     * way back, not only the first one.
     *
     * @param content a block's inline content
     * @param ctx     the render context
     * @return the anchors to place, in citation order; empty when the block cites no fresh note
     */
    static List<String> footnoteBackAnchors(List<InlineNode> content, RenderContext ctx) {
        List<String> anchors = new ArrayList<>();
        for (String anchor = ctx.footnoteBackAnchor(content); anchor != null;
             anchor = ctx.footnoteBackAnchor(content)) {
            anchors.add(anchor);
        }
        return anchors;
    }

    /**
     * Adds {@code body} to {@code host} inside one bare section per anchor, nested in the order
     * given, each section declaring one of {@code anchors}; with no anchors, {@code body} is added
     * to {@code host} itself. A node declares one anchor, so a block that has to declare several
     * (one per footnote it is the first to cite) keeps its own anchor and is wrapped once for each
     * of the others. A bare section draws nothing and takes no space: the block lays out and splits
     * across pages as without it, a DOCX gains only the anchor's bookmark at the start of the
     * block's first paragraph, and each anchor lands at the block's top, not at its cite.
     *
     * @param host    the section the block goes into
     * @param anchors the extra anchors, outermost first
     * @param body    adds the block to the section it is given
     */
    static void nestInAnchors(SectionBuilder host, List<String> anchors, Consumer<SectionBuilder> body) {
        nestInAnchors(host, anchors, 0, body);
    }

    private static void nestInAnchors(SectionBuilder host, List<String> anchors, int from,
                                      Consumer<SectionBuilder> body) {
        if (from >= anchors.size()) {
            body.accept(host);
            return;
        }
        host.addSection(s -> {
            s.anchor(anchors.get(from));
            nestInAnchors(s, anchors, from + 1, body);
        });
    }

    /**
     * Renders a heading as a styled paragraph with space above it, attaches a PDF
     * bookmark (outline entry) at its level so the rendered document gets a navigable
     * heading tree in the viewer's outline pane, and declares a GitHub-style anchor so
     * {@code [text](#heading)} links can jump to it.
     *
     * <p>Unless the theme turns {@link PageTokens#keepHeadingWithNext()} off, the
     * paragraph is wrapped in a one-child section marked
     * {@link SectionBuilder#keepWithNext()}, so a heading that would otherwise be
     * stranded at the bottom of a page — with nothing or a single line of its body
     * under it — moves down to join the block it introduces. The flag lives on the
     * section because it is a node-level pagination property and a paragraph cannot
     * carry it; the bookmark and the anchor stay on the paragraph, so outline and
     * link destinations resolve to the heading's own position exactly as before.</p>
     *
     * <p>A heading that is the first to cite footnotes places their back-anchors on bare
     * sections around its paragraph, inside the {@code keepWithNext} section, so each note links
     * back to the heading while the heading keeps its slug, its outline entry and its
     * keep-with-next.</p>
     *
     * <p>Like a body paragraph, a heading runs the way its first strong letter does, so one
     * that opens with Arabic runs right to left and sits at the right edge.</p>
     */
    public static final class HeadingRenderer implements NodeRenderer<HeadingNode> {
        @Override
        public void render(HeadingNode node, SectionBuilder host, RenderContext ctx) {
            InlineStyle base = ctx.headingInline(node.level());
            RichText rich = ctx.toRich(node.content(), base);
            double above = ctx.styles().headingSpaceAbove(node.level());
            String title = ctx.inline().plainText(node.content()).strip();
            // Use the slug planned up front (so a [TOC] above the headings links to the same anchor),
            // falling back to an on-the-fly slug if this heading was somehow not planned.
            String planned = ctx.headingSlug(node);
            String anchor = planned != null ? planned : ctx.headingAnchor(title);
            Consumer<ParagraphBuilder> paragraph = p -> {
                p.rich(rich).textStyle(ownStyle(base.family())).margin(new DocumentInsets(above, 0, 0, 0))
                        .anchor(anchor).direction(TextDirection.AUTO);
                if (!title.isEmpty()) {
                    // The outline level is zero-based (0 is a root entry): H1 is 0, H6 is 5. DOCX
                    // export takes it as Word's heading level, so passing the Markdown level would
                    // make an H1 Word's "heading 2".
                    p.bookmark(new DocumentBookmarkOptions(title, node.level() - 1));
                }
            };
            List<String> backAnchors = footnoteBackAnchors(node.content(), ctx);
            if (ctx.tokens().page().keepHeadingWithNext()) {
                host.addSection(s -> {
                    s.keepWithNext();
                    nestInAnchors(s, backAnchors, in -> in.addParagraph(paragraph));
                });
            } else {
                nestInAnchors(host, backAnchors, in -> in.addParagraph(paragraph));
            }
        }
    }

    /**
     * Renders a paragraph of inline content. It runs the way its first strong letter does
     * (the engine's automatic direction), so a paragraph that opens with Arabic runs right to
     * left and sits at the right edge; a heading does the same.
     */
    public static final class ParagraphRenderer implements NodeRenderer<ParagraphNode> {
        @Override
        public void render(ParagraphNode node, SectionBuilder host, RenderContext ctx) {
            if (node.content().isEmpty()) {
                return;
            }
            InlineStyle base = ctx.paragraphInline();
            RichText rich = ctx.toRich(node.content(), base);
            double lineSpacing = ctx.styles().lineLeading(ctx.tokens().typography().bodySize());
            // For every footnote this paragraph is the first to cite, an anchor the note links back
            // to: the first on the paragraph, each other one on a bare section around it.
            List<String> backAnchors = footnoteBackAnchors(node.content(), ctx);
            String own = backAnchors.isEmpty() ? null : backAnchors.get(0);
            List<String> around = backAnchors.isEmpty() ? backAnchors : backAnchors.subList(1, backAnchors.size());
            nestInAnchors(host, around, in -> in.addParagraph(p -> {
                p.rich(rich).textStyle(ownStyle(base.family())).lineSpacing(lineSpacing)
                        .direction(TextDirection.AUTO);
                if (own != null) {
                    p.anchor(own);
                }
            }));
        }
    }

    /**
     * Renders a fenced/indented code block as a rounded, padded panel — one paragraph per
     * line, with syntax highlighting (the theme's {@code SyntaxHighlighter}) painting each
     * token. Whitespace is kept exactly: spaces become non-breaking so indentation survives
     * and long lines do not reflow mid-token.
     */
    public static final class CodeBlockRenderer implements NodeRenderer<CodeBlockNode> {
        @Override
        public void render(CodeBlockNode node, SectionBuilder host, RenderContext ctx) {
            MarkdownStyles.CodeBlockStyle style = ctx.styles().codeBlock();
            List<CodeToken> tokens = ctx.highlighter().highlight(node.code(), node.language());
            List<RichText> lines = toColouredLines(tokens, style, ctx);
            DocumentTextStyle plainStyle = codeTokenStyle(style, style.textColor());
            host.addSection(panel -> {
                panel.softPanel(style.background(), style.cornerRadius(), style.padding());
                panel.keepTogether();
                panel.spacing(1);
                for (RichText line : lines) {
                    if (line == null) {
                        panel.addParagraph(p -> p.text(" ").textStyle(plainStyle).lineSpacing(style.lineSpacing()));
                    } else {
                        panel.addParagraph(p -> p.rich(line).lineSpacing(style.lineSpacing()));
                    }
                }
            });
        }

        /** Splits the token stream into per-line rich text; a {@code null} entry is a blank line. */
        private static List<RichText> toColouredLines(List<CodeToken> tokens,
                                                      MarkdownStyles.CodeBlockStyle style, RenderContext ctx) {
            List<RichText> lines = new ArrayList<>();
            RichText line = RichText.empty();
            boolean hasContent = false;
            for (CodeToken token : tokens) {
                DocumentTextStyle tokenStyle = codeTokenStyle(style, ctx.styles().syntaxColor(token.type()));
                String[] parts = token.text().split("\n", -1);
                for (int i = 0; i < parts.length; i++) {
                    if (i > 0) {
                        lines.add(hasContent ? line : null);
                        line = RichText.empty();
                        hasContent = false;
                    }
                    String piece = preserveWhitespace(parts[i]);
                    if (!piece.isEmpty()) {
                        // Emoji (🔴 🟢 🚀 …) have no glyph in any PDF font and would render as "?"
                        // even inside code; draw them as the inline renderer does (the rest stays
                        // verbatim).
                        UnicodeEmoji emoji = ctx.inline().typedEmoji();
                        if (EmojiShapes.contains(piece, emoji)) {
                            EmojiShapes.append(line, piece, tokenStyle, style.size(), emoji);
                        } else {
                            line.style(piece, tokenStyle);
                        }
                        hasContent = true;
                    }
                }
            }
            lines.add(hasContent ? line : null);
            return lines;
        }

        private static DocumentTextStyle codeTokenStyle(MarkdownStyles.CodeBlockStyle style, DocumentColor color) {
            return DocumentTextStyle.builder()
                    .fontName(style.family().resolve(false, false))
                    .size(style.size())
                    .color(color)
                    .decoration(DocumentTextDecoration.DEFAULT)
                    .build();
        }

        /** Non-breaking spaces keep indentation and prevent mid-line reflow in the monospace panel. */
        private static String preserveWhitespace(String text) {
            return text.replace("\t", "    ").replace(" ", " ");
        }
    }

    /**
     * Renders an unsupported block's raw source as muted monospace text. The default,
     * lenient behaviour: surface content the mapper could not model rather than lose it.
     */
    public static final class UnsupportedBlockRenderer implements NodeRenderer<UnsupportedBlockNode> {
        @Override
        public void render(UnsupportedBlockNode node, SectionBuilder host, RenderContext ctx) {
            MarkdownStyles.CodeBlockStyle style = ctx.styles().codeBlock();
            DocumentTextStyle rawStyle = DocumentTextStyle.builder()
                    .fontName(style.family().resolve(false, false))
                    .size(style.size())
                    .color(ctx.tokens().colors().muted())
                    .decoration(DocumentTextDecoration.DEFAULT)
                    .build();
            // stripTrailing drops the source's trailing newline so it does not render as a
            // spurious blank line; render in a tight panel (like code) so a multi-line raw
            // block reads as one cohesive, page-break-safe chunk rather than loose paragraphs.
            String raw = node.raw().stripTrailing();
            String[] lines = raw.isEmpty() ? new String[]{" "} : raw.split("\n", -1);
            host.addSection(panel -> {
                panel.softPanel(style.background(), style.cornerRadius(), style.padding());
                panel.keepTogether();
                panel.spacing(1);
                for (String line : lines) {
                    String content = line.isEmpty() ? " " : line;
                    panel.addParagraph(p -> p.text(content).textStyle(rawStyle).lineSpacing(style.lineSpacing()));
                }
            });
        }
    }

    /** Renders a blockquote as a left-accented aside whose children are recoloured. */
    public static final class QuoteRenderer implements NodeRenderer<QuoteNode> {
        @Override
        public void render(QuoteNode node, SectionBuilder host, RenderContext ctx) {
            MarkdownStyles.QuoteStyle style = ctx.styles().quote();
            double padding = style.padding();
            // The children sit inside the padding on both sides and the bar on the left.
            RenderContext childCtx = ctx.withTextColor(style.textColor())
                    .withAvailableWidth(ctx.availableWidth() - 2 * padding - style.barWidth());
            host.addSection(quote -> {
                quote.fillColor(style.background());
                // Round only the right corners so the plate sits flush against the left accent bar.
                quote.cornerRadius(DocumentCornerRadius.right(style.cornerRadius()));
                quote.accentLeft(style.barColor(), style.barWidth());
                quote.padding(new DocumentInsets(padding, padding, padding, padding + style.barWidth()));
                quote.keepTogether();
                childCtx.renderBlocks(node.content(), quote);
            });
        }
    }

    /** Renders a thematic break as a horizontal rule. */
    public static final class ThematicBreakRenderer implements NodeRenderer<ThematicBreakNode> {
        @Override
        public void render(ThematicBreakNode node, SectionBuilder host, RenderContext ctx) {
            MarkdownStyles.RuleStyle style = ctx.styles().rule();
            double width = Math.min(style.width(), ctx.availableWidth());
            host.addLine(line -> line.horizontal(width).color(style.color()).thickness(style.thickness()));
        }
    }

    /**
     * Renders an image at its own size, one pixel to one point, made smaller (aspect ratio kept)
     * only to fit the width it stands in and the height of the page's text area; a small image is
     * never enlarged. An image that cannot be resolved falls back to its alt text in muted italic
     * (its source when the alt text is empty).
     *
     * <p>It resolves through the image resolver of {@link RenderContext#inline()}, so block and
     * inline images resolve alike, and through {@link RenderContext#images()} when the inline
     * renderer has none.</p>
     */
    public static final class ImageRenderer implements NodeRenderer<ImageNode> {
        @Override
        public void render(ImageNode node, SectionBuilder host, RenderContext ctx) {
            // The inline renderer's resolver, when it has one, is the composer's: it gives nothing
            // for an image the outputs cannot draw. ctx.images() is the theme's own resolver.
            ImageResolver resolver = ctx.inline().imageResolverOrNull();
            Optional<byte[]> bytes = (resolver == null ? ctx.images() : resolver).resolve(node.source());
            if (bytes.isPresent() && bytes.get().length > 0) {
                byte[] data = bytes.get();
                // Given no size, the engine draws an image at its own size; a larger one is given
                // the size that fits, by one scale for both sides, so no box is left around it.
                double[] size = InlineRenderer.pixelSize(data);
                double scale = size == null ? 1.0
                        : Math.min(1.0, Math.min(ctx.availableWidth() / size[0], pageTextHeight(ctx) / size[1]));
                host.addImage(img -> {
                    // The DOCX writes it as the picture's description; empty means none (the
                    // engine keeps its default), as Markdown's empty alt marks a decorative image.
                    img.source(data).altText(node.alt());
                    if (scale < 1.0) {
                        img.size(size[0] * scale, size[1] * scale);
                    }
                });
            } else {
                String alt = node.alt().isEmpty() ? node.source() : node.alt();
                DocumentTextStyle muted = DocumentTextStyle.builder()
                        .fontName(ctx.tokens().typography().bodyFamily().resolve(false, false))
                        .size(ctx.tokens().typography().bodySize())
                        .color(ctx.tokens().colors().muted())
                        .decoration(DocumentTextDecoration.ITALIC)
                        .build();
                host.addParagraph(p -> p.text("[" + alt + "]").textStyle(muted));
            }
        }

        /** The height of the page's text area: the page less its top and bottom margins. */
        private static double pageTextHeight(RenderContext ctx) {
            var page = ctx.tokens().page();
            return page.pageSize().height() - page.margin().top() - page.margin().bottom();
        }
    }

    /**
     * Default {@code :::} custom-block renderer: routes a block to the renderer registered
     * for its {@code type} (via {@code registry.registerCustomBlock(...)}), falling back to
     * the callout style for unbound types. This is the per-type extension seam.
     */
    public static final class CustomBlockDispatchRenderer implements NodeRenderer<CustomBlockNode> {
        private final NodeRenderer<CustomBlockNode> fallback = new CalloutRenderer();

        @Override
        public void render(CustomBlockNode node, SectionBuilder host, RenderContext ctx) {
            NodeRenderer<CustomBlockNode> renderer = ctx.customBlockRenderer(node.type());
            (renderer != null ? renderer : fallback).render(node, host, ctx);
        }
    }

    /**
     * Renders YAML front matter as a title block: the {@code title}, an italic
     * {@code subtitle}, and an {@code author} · {@code date} line, above a divider rule.
     * Unknown keys are ignored (they remain on the node for programmatic use).
     */
    public static final class FrontMatterRenderer implements NodeRenderer<FrontMatterNode> {
        @Override
        public void render(FrontMatterNode node, SectionBuilder host, RenderContext ctx) {
            String title = node.first("title");
            String subtitle = node.first("subtitle");
            String meta = joinMeta(node.first("author"), node.first("date"));
            if (title == null && subtitle == null && meta.isEmpty()) {
                return; // metadata only — nothing to render
            }

            var typo = ctx.tokens().typography();
            var colors = ctx.tokens().colors();

            if (title != null) {
                DocumentTextStyle titleStyle = DocumentTextStyle.builder()
                        .fontName(typo.headingFamily().resolve(false, false))
                        .size(typo.headingSize(1) * 1.25)
                        .color(colors.heading())
                        .decoration(DocumentTextDecoration.BOLD)
                        .build();
                host.addParagraph(p -> p.text(title).textStyle(titleStyle));
            }
            if (subtitle != null) {
                DocumentTextStyle subtitleStyle = DocumentTextStyle.builder()
                        .fontName(typo.bodyFamily().resolve(false, false))
                        .size(typo.bodySize() * 1.15)
                        .color(colors.muted())
                        .decoration(DocumentTextDecoration.ITALIC)
                        .build();
                host.addParagraph(p -> p.text(subtitle).textStyle(subtitleStyle)
                        .margin(new DocumentInsets(2, 0, 0, 0)));
            }
            if (!meta.isEmpty()) {
                DocumentTextStyle metaStyle = DocumentTextStyle.builder()
                        .fontName(typo.bodyFamily().resolve(false, false))
                        .size(typo.bodySize())
                        .color(colors.muted())
                        .decoration(DocumentTextDecoration.DEFAULT)
                        .build();
                host.addParagraph(p -> p.text(meta).textStyle(metaStyle)
                        .margin(new DocumentInsets(4, 0, 0, 0)));
            }
            MarkdownStyles.RuleStyle rule = ctx.styles().rule();
            host.addLine(line -> line.horizontal(rule.width()).color(rule.color()).thickness(rule.thickness()));
        }

        private static String joinMeta(String author, String date) {
            if (author != null && date != null) {
                return author + "  ·  " + date;
            }
            return author != null ? author : (date != null ? date : "");
        }
    }

    /**
     * Renders a GitHub-style alert (`> [!NOTE]`, …) as a colour-coded, left-accented
     * callout with a bold title line in the alert's colour.
     */
    public static final class AlertRenderer implements NodeRenderer<AlertNode> {
        /** Icon height relative to the title's body size, so the glyph reads a touch taller than the caps. */
        private static final double ICON_SIZE_FACTOR = 1.15;

        @Override
        public void render(AlertNode node, SectionBuilder host, RenderContext ctx) {
            MarkdownStyles.CalloutStyle style = ctx.styles().callout();
            DocumentColor accent = accentFor(node.type(), ctx.tokens().alertColors());
            DocumentColor background = accent.withOpacity(0.12);
            DocumentTextStyle titleStyle = DocumentTextStyle.builder()
                    .fontName(ctx.tokens().typography().bodyFamily().resolve(false, false))
                    .size(ctx.tokens().typography().bodySize())
                    .color(accent)
                    .decoration(DocumentTextDecoration.BOLD)
                    .build();
            double iconSize = ctx.tokens().typography().bodySize() * ICON_SIZE_FACTOR;
            RenderContext childCtx = panelContent(ctx, style);
            host.addSection(panel -> {
                // Round only the right corners — the left edge meets the accent bar.
                panel.softPanel(background, DocumentCornerRadius.right(style.cornerRadius()), style.padding());
                panel.accentLeft(accent, style.accentWidth());
                panel.keepTogether();
                // The spacer after the icon has no style of its own: it takes the paragraph's.
                panel.addParagraph(p -> p.textStyle(ownStyle(ctx.tokens().typography().bodyFamily()))
                        .rich(rich -> {
                            if (AlertIcons.append(rich, node.type(), accent, iconSize)) {
                                rich.plain("  ");
                            }
                            rich.style(node.type().title(), titleStyle);
                        }));
                childCtx.renderBlocks(node.content(), panel);
            });
        }

        /**
         * The context for a callout panel's children: the panel's padding on both sides. The
         * accent bar is drawn over the left padding and takes no width of its own.
         */
        static RenderContext panelContent(RenderContext ctx, MarkdownStyles.CalloutStyle style) {
            return ctx.withAvailableWidth(ctx.availableWidth() - 2 * style.padding());
        }

        private static DocumentColor accentFor(AlertType type, AlertColors colors) {
            switch (type) {
                case TIP:
                    return colors.tip();
                case IMPORTANT:
                    return colors.important();
                case WARNING:
                    return colors.warning();
                case CAUTION:
                    return colors.caution();
                case NOTE:
                default:
                    return colors.note();
            }
        }
    }

    /** Renders a {@code :::} custom block as a tinted, left-accented callout. */
    public static final class CalloutRenderer implements NodeRenderer<CustomBlockNode> {
        @Override
        public void render(CustomBlockNode node, SectionBuilder host, RenderContext ctx) {
            MarkdownStyles.CalloutStyle style = ctx.styles().callout();
            DocumentColor accent = accentFor(node.variant(), ctx.tokens().alertColors(), style.accent());
            DocumentColor background = accent.withOpacity(0.12);
            RenderContext childCtx = AlertRenderer.panelContent(ctx, style);
            host.addSection(panel -> {
                // Round only the right corners — the left edge meets the accent bar.
                panel.softPanel(background, DocumentCornerRadius.right(style.cornerRadius()), style.padding());
                panel.accentLeft(accent, style.accentWidth());
                panel.keepTogether();
                childCtx.renderBlocks(node.content(), panel);
            });
        }

        private static DocumentColor accentFor(String variant, AlertColors colors, DocumentColor fallback) {
            if (variant == null) {
                return fallback;
            }
            switch (variant.toLowerCase(java.util.Locale.ROOT)) {
                case "warning":
                case "caution":
                    return colors.calloutWarning();
                case "info":
                case "note":
                    return colors.calloutInfo();
                case "error":
                case "danger":
                    return colors.calloutError();
                case "success":
                case "tip":
                    return colors.calloutSuccess();
                default:
                    return fallback;
            }
        }
    }
}
