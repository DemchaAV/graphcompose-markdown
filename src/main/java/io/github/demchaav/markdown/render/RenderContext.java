package io.github.demchaav.markdown.render;

import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.dsl.SectionBuilder;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.font.FontFamilyDefinition;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.extension.SyntaxHighlighter;
import io.github.demchaav.markdown.model.AlertNode;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.style.InlineStyle;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * The context handed to every {@link NodeRenderer}: theme styles, the inline
 * renderer, the image resolver, and block dispatch.
 *
 * <p>A context can be derived with an inherited text colour
 * ({@link #withTextColor(DocumentColor)}) so container renderers (blockquotes,
 * callouts) recolour their nested content while still delegating to the shared
 * block renderers — that delegation is what lets components be reused rather
 * than re-implemented per container.</p>
 *
 * <p>A context also carries the {@linkplain #availableWidth() width available} to the
 * block being rendered. Container renderers derive a narrower context for their
 * children ({@link #withAvailableWidth(double)}), so a table or a rule inside a list
 * item, a quote or a callout is sized to that container, not to the page.</p>
 *
 * <p>A context, and every context derived from it, belongs to one render on one thread: they
 * share that render's bookkeeping and the session its tables measure their text in. The
 * composer creates a new context for each render.</p>
 */
public final class RenderContext {

    private final MarkdownTheme theme;
    private final MarkdownStyles styles;
    private final InlineRenderer inlineRenderer;
    private final ImageResolver imageResolver;
    private final DocumentColor inheritedTextColor;
    private final double availableWidth;
    private final RenderState state;
    private final Measuring measuring;

    /**
     * The probe session the tables and lists of one render measure their text in, shared by
     * every context derived from the same constructor call. It is open only while
     * {@link #renderBlocks} runs: the outermost call closes it when it returns or fails, so it
     * never outlives the render that opened it.
     */
    private static final class Measuring {
        /** How many {@link #renderBlocks} calls are running, nested ones included. */
        private int depth;
        private Supplier<DocumentSession> sessions = TableColumnWidths::probeSession;
        private TableColumnWidths.Probe probe;

        /** Closes the probe; a failure to close is added to {@code failure} when there is one. */
        private void close(Throwable failure) {
            TableColumnWidths.Probe open = probe;
            probe = null;
            if (open == null) {
                return;
            }
            if (failure == null) {
                open.close();
                return;
            }
            try {
                open.close();
            } catch (Throwable closing) {
                failure.addSuppressed(closing); // the render's own failure is the one thrown
            }
        }
    }

    /**
     * Creates a render context. Each context created through this constructor
     * starts a fresh document scope (heading-anchor and footnote bookkeeping);
     * derived contexts ({@link #withTextColor(DocumentColor)},
     * {@link #withAvailableWidth(double)}) share that scope. The
     * {@linkplain #availableWidth() available width} starts as the theme's
     * content width ({@code tokens().page().contentWidth()}).
     *
     * @param theme          the active theme
     * @param styles         the style facade over the theme tokens
     * @param inlineRenderer the inline renderer
     * @param imageResolver  the image resolver
     */
    public RenderContext(MarkdownTheme theme, MarkdownStyles styles,
                         InlineRenderer inlineRenderer, ImageResolver imageResolver) {
        this(theme, styles, inlineRenderer, imageResolver, null,
                styles.tokens().page().contentWidth(), new RenderState(), new Measuring());
    }

    private RenderContext(MarkdownTheme theme, MarkdownStyles styles, InlineRenderer inlineRenderer,
                          ImageResolver imageResolver, DocumentColor inheritedTextColor,
                          double availableWidth, RenderState state, Measuring measuring) {
        this.theme = theme;
        this.styles = styles;
        this.inlineRenderer = inlineRenderer;
        this.imageResolver = imageResolver;
        this.inheritedTextColor = inheritedTextColor;
        this.availableWidth = availableWidth;
        this.state = state;
        this.measuring = measuring;
    }

    /** @return the style facade */
    public MarkdownStyles styles() {
        return styles;
    }

    /** @return the design tokens */
    public MarkdownTokens tokens() {
        return styles.tokens();
    }

    /** @return the inline renderer */
    public InlineRenderer inline() {
        return inlineRenderer;
    }

    /** @return the image resolver */
    public ImageResolver images() {
        return imageResolver;
    }

    /** @return the code syntax highlighter */
    public SyntaxHighlighter highlighter() {
        return theme.highlighter();
    }

    /** @return the base inline style for body paragraphs, honouring any inherited text colour */
    public InlineStyle paragraphInline() {
        return inheritedTextColor == null ? styles.paragraphInline() : styles.bodyInlineFor(inheritedTextColor);
    }

    /**
     * @param level the heading level
     * @return the base inline style for a heading
     */
    public InlineStyle headingInline(int level) {
        return styles.headingInline(level);
    }

    /**
     * Convenience: render inline nodes against a base style.
     *
     * @param nodes the inline nodes
     * @param base  the base style
     * @return the rich text
     */
    public RichText toRich(List<InlineNode> nodes, InlineStyle base) {
        return inlineRenderer.render(nodes, base);
    }

    /**
     * Returns a context that renders subsequent body text in the given colour.
     *
     * @param color the inherited text colour
     * @return a derived context
     */
    public RenderContext withTextColor(DocumentColor color) {
        return new RenderContext(theme, styles, inlineRenderer, imageResolver, color, availableWidth, state,
                measuring);
    }

    /**
     * The width, in points, that a block rendered with this context may take: the theme's
     * content width at the top level of the document, less the horizontal insets of every
     * container around it that passes its width down (the built-in ones do: list indent,
     * quote padding and bar, panel padding).
     * Blocks that size themselves rather than wrap, such as tables and rules, use it so
     * they stay inside their container.
     *
     * @return the available width in points
     */
    public double availableWidth() {
        return availableWidth;
    }

    /**
     * The font families the theme registers in the render session, for a renderer that measures
     * its content in a session of its own (tables do) and must see the same fonts.
     *
     * @return the theme's font families
     */
    List<FontFamilyDefinition> fontFamilies() {
        return theme.fontFamilies();
    }

    /**
     * Returns a context for the children of a container whose content area is
     * {@code width} points wide. A container renderer that insets its children
     * (padding, margin, indent) passes {@code availableWidth()} less those insets here,
     * so a table or a rule inside it fits. Everything else — the inherited text
     * colour and the document scope (heading anchors, footnotes) — is kept. A negative
     * width (insets wider than the parent's width, in very deep nesting) is kept as zero.
     *
     * @param width the width of the container's content area, in points
     * @return a derived context
     * @throws IllegalArgumentException if {@code width} is not a finite number
     */
    public RenderContext withAvailableWidth(double width) {
        if (!Double.isFinite(width)) {
            throw new IllegalArgumentException("available width must be finite: " + width);
        }
        return new RenderContext(theme, styles, inlineRenderer, imageResolver, inheritedTextColor,
                Math.max(0, width), state, measuring);
    }

    /**
     * Measures the columns of a table (or a list's markers) as {@link TableColumnWidths#measure}
     * does. While {@link #renderBlocks} runs, every measurement of the render shares one probe
     * session; outside it, each measurement opens and closes a session of its own.
     *
     * @param columns the cells of each column, header first
     * @return the natural and the widest-word width of each column, in points
     */
    TableColumnWidths.Content measureColumns(List<List<RichText>> columns) {
        if (measuring.depth == 0) {
            return TableColumnWidths.measure(columns, fontFamilies(), measuring.sessions);
        }
        if (measuring.probe == null) {
            measuring.probe = new TableColumnWidths.Probe(fontFamilies(), measuring.sessions);
        }
        return measuring.probe.measure(columns);
    }

    /**
     * Where this render's probe sessions come from; for tests that look at the sessions opened.
     *
     * @param sessions opens a new, empty probe session
     * @throws IllegalStateException while {@link #renderBlocks} runs
     */
    void probeSessions(Supplier<DocumentSession> sessions) {
        if (measuring.depth != 0) {
            throw new IllegalStateException("the probe sessions are set before a render, not during one");
        }
        measuring.sessions = sessions;
    }

    /**
     * Returns a document-unique anchor slug for a heading, so a rendered heading
     * can declare a named PDF destination that {@code [text](#slug)} links jump to.
     * Matches GitHub's slug scheme, including {@code -1}/{@code -2} suffixes for
     * duplicate heading text.
     *
     * @param title the heading's plain text
     * @return a document-unique anchor name (never blank)
     */
    public String headingAnchor(String title) {
        return state.headingAnchor(title);
    }

    /**
     * Plans a stable slug anchor for every heading in the document and records the ordered
     * table-of-contents entries. Call this once before rendering so a {@code [TOC]} that appears
     * above its headings links to the same slugs the headings declare.
     *
     * @param document the document about to be rendered
     */
    public void planHeadings(MarkdownDocument document) {
        List<RenderState.HeadingRef> refs = new ArrayList<>();
        collectHeadings(document.blocks(), refs);
        state.planHeadings(refs);
    }

    /**
     * Collects headings depth-first, in document order. The container types recursed into here MUST
     * mirror the ones the renderers recurse into (QuoteRenderer, AlertRenderer, CustomBlock/Callout,
     * ListRenderer, FootnotesRenderer in {@code BuiltinRenderers}); if a new container node type is
     * added there, add it here too, or headings inside it drop out of the TOC and slug plan.
     */
    private void collectHeadings(List<MarkdownNode> blocks, List<RenderState.HeadingRef> out) {
        for (MarkdownNode block : blocks) {
            if (block instanceof HeadingNode heading) {
                out.add(new RenderState.HeadingRef(heading, inlineRenderer.plainText(heading.content()).strip()));
            } else if (block instanceof QuoteNode quote) {
                collectHeadings(quote.content(), out);
            } else if (block instanceof AlertNode alert) {
                collectHeadings(alert.content(), out);
            } else if (block instanceof CustomBlockNode custom) {
                collectHeadings(custom.content(), out);
            } else if (block instanceof ListNode list) {
                for (ListItemNode item : list.items()) {
                    collectHeadings(item.content(), out);
                }
            } else if (block instanceof FootnotesNode notes) {
                for (FootnoteDefinitionNode definition : notes.definitions()) {
                    collectHeadings(definition.content(), out);
                }
            }
        }
    }

    /**
     * Whether the planned document contains at least one heading that yields a PDF bookmark
     * (i.e. a heading with non-empty plain text). Meaningful after {@link #planHeadings};
     * used to decide whether opening the viewer's outline panel is worthwhile.
     *
     * @return {@code true} if at least one bookmarkable heading was planned
     */
    public boolean hasBookmarkableHeading() {
        return state.tocEntries().stream().anyMatch(entry -> !entry.text().isEmpty());
    }

    /**
     * Returns the anchor slug that {@link #planHeadings} assigned to this heading node — the same
     * slug the built-in heading renderer declares and that {@code [TOC]} / {@code [text](#slug)}
     * links resolve to. A custom {@code NodeRenderer<HeadingNode>} should call this (rather than
     * {@link #headingAnchor(String)}, which allocates a <em>fresh</em> slug and would desync the
     * anchor from the planned links) to stay navigable.
     *
     * @param node the heading node being rendered
     * @return the planned slug, or {@code null} if the heading was not part of the planned document
     */
    public String headingSlug(HeadingNode node) {
        return state.slugFor(node);
    }

    /**
     * Returns the document's headings as ordered table-of-contents entries, meaningful after
     * {@link #planHeadings}. Exposed so a custom {@code NodeRenderer<TocNode>} (for example a
     * page-numbered book contents) can build its own contents from the same planned entries the
     * default {@code [TOC]} renderer uses.
     *
     * @return the planned TOC entries in document order (empty before planning)
     */
    public List<TocEntry> tocEntries() {
        return state.tocEntries();
    }

    /**
     * Returns the back-reference anchor ({@code fnref-N}) to place on a block that
     * is the first to reference a footnote, or {@code null} if the block references
     * no fresh footnote. The footnote's note then links back to this anchor.
     *
     * <p>Each call marks the anchor it returns placed, so the next call on the same content
     * returns the block's next fresh footnote: a block that cites several asks until it gets
     * {@code null} and declares every anchor it got (the built-in renderers keep the first on the
     * block and put each other one on a bare section around it; a note's first paragraph, whose own
     * anchor is the note's, puts them all on sections).</p>
     *
     * <p>A note whose anchor was never handed out — cited only in an image's alt text, or only
     * by a custom renderer that does not call this method — gets its number as plain text, with
     * no link back, rather than a link to an anchor that does not exist. One exception: the notes
     * are drawn in number order, so a note cited only inside a note drawn after it is linked on the
     * assumption that the citing block calls this method, as every built-in renderer does; a
     * custom renderer that draws blocks inside notes should call it too.</p>
     *
     * @param content the block's inline content
     * @return the {@code fnref-N} anchor to declare, or {@code null}
     */
    public String footnoteBackAnchor(List<InlineNode> content) {
        return state.footnoteBackAnchor(content);
    }

    /**
     * Whether the back-reference anchor of footnote {@code number} has been handed out by
     * {@link #footnoteBackAnchor}, so that its note has a citation to link back to.
     *
     * @param number the footnote's number
     * @return {@code true} once a block took its anchor
     */
    boolean footnoteBackAnchorPlaced(int number) {
        return state.footnoteBackAnchorPlaced(number);
    }

    /**
     * Whether {@code content} references a footnote whose back-reference anchor has not been
     * placed yet, so that the block it is rendered in would place one: the question
     * {@link #footnoteBackAnchor} answers, asked without placing anything.
     *
     * @param content a block's inline content
     * @return {@code true} if the content references a fresh footnote
     */
    boolean hasFreshFootnote(List<InlineNode> content) {
        return state.hasFreshFootnote(content);
    }

    /**
     * Whether this render builds the document for DOCX output. The composer builds a slightly
     * different document per output, and tells the inline renderer which by keeping typed emoji
     * as text for DOCX alone; this reads that choice, so a renderer that builds a node only for
     * Word follows the same one. The PDF, the page images and the diagnostics check are built
     * with it {@code false}.
     *
     * @return {@code true} when the document is built for DOCX
     */
    boolean wordOutput() {
        return inlineRenderer.typedEmoji() == UnicodeEmoji.none();
    }

    /**
     * Renders a single block into the host via its registered renderer.
     *
     * @param node the block node
     * @param host the host section
     */
    public void renderBlock(MarkdownNode node, SectionBuilder host) {
        theme.registry().render(node, host, this);
    }

    /**
     * Returns the renderer bound to a {@code :::} custom-block type, or {@code null}.
     * Used by the default custom-block dispatcher to route by type.
     *
     * @param type the custom-block type
     * @return the type-specific renderer, or {@code null} for the default
     */
    public NodeRenderer<CustomBlockNode> customBlockRenderer(String type) {
        return theme.registry().customBlockRenderer(type);
    }

    /**
     * Renders a sequence of blocks into the host, setting uniform block spacing.
     *
     * <p>The tables and lists rendered through it, nested ones included, measure their text in
     * one session, opened once and closed when the outermost call returns or fails; blocks
     * rendered one by one with {@link #renderBlock}, outside such a call, measure each table
     * in a session of its own, with the same result, more slowly.</p>
     *
     * @param nodes the block nodes
     * @param host  the host section
     */
    public void renderBlocks(List<MarkdownNode> nodes, SectionBuilder host) {
        host.spacing(styles.blockSpacing());
        // The tables and lists rendered below share one probe session, closed by the outermost
        // call when it returns or fails (see Measuring).
        measuring.depth++;
        Throwable failure = null;
        try {
            for (MarkdownNode node : nodes) {
                renderBlock(node, host);
            }
        } catch (Throwable t) {
            failure = t;
            throw t;
        } finally {
            if (--measuring.depth == 0) {
                measuring.close(failure);
            }
        }
    }
}
