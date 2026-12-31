package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.emoji.EmojiLibrary;
import com.demcha.compose.document.image.DocumentImageData;
import com.demcha.compose.document.node.DocumentLinkOptions;
import com.demcha.compose.document.node.InlineImageAlignment;
import com.demcha.compose.font.FontName;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentInsets;
import com.demcha.compose.document.style.DocumentTextDecoration;
import com.demcha.compose.document.style.DocumentTextStyle;
import com.demcha.compose.document.svg.SvgIcon;
import io.github.demchaav.markdown.extension.EmojiResolver;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.model.inline.CodeRun;
import io.github.demchaav.markdown.model.inline.EmojiRun;
import io.github.demchaav.markdown.model.inline.EmphasisRun;
import io.github.demchaav.markdown.model.inline.FootnoteRefRun;
import io.github.demchaav.markdown.model.inline.ImageRun;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.LineBreakRun;
import io.github.demchaav.markdown.model.inline.LinkRun;
import io.github.demchaav.markdown.model.inline.StrikethroughRun;
import io.github.demchaav.markdown.model.inline.StrongRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.model.inline.UnsupportedInlineRun;
import io.github.demchaav.markdown.theme.style.InlineStyle;
import io.github.demchaav.markdown.theme.tokens.FontFamily;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Iterator;
import java.util.List;
import java.util.Optional;

/**
 * Flattens a tree of {@link InlineNode}s into a GraphCompose {@link RichText}.
 *
 * <p>Bold and italic are accumulated down the tree and expressed through
 * {@link DocumentTextDecoration} on the base font family (GraphCompose 2.5+ resolves
 * the concrete font face from the decoration in both PDF and DOCX). Because
 * {@link DocumentTextDecoration} is a single enum, {@code UNDERLINE} takes precedence on
 * underlined links and {@code STRIKETHROUGH} takes precedence on struck runs; when link
 * underlining is turned off, links preserve bold, italic and strikethrough decorations.
 * Inline code switches to the code font and colour. Emoji shortcodes resolve in order:
 * an image from the theme's {@link EmojiResolver} (the override seam), else a vector
 * colour glyph from the optional {@code graph-compose-emoji} artifact, else literal
 * {@code :shortcode:} text in the surrounding style. A Unicode emoji typed in the text
 * ({@code 🚀}) is drawn as the same vector glyph when the artifact holds it, and otherwise stays
 * text, which the document's diagnostics report when the font has no glyph for it;
 * {@link #withTypedEmojiDrawn(boolean)} keeps every typed emoji as text. An inline image
 * ({@code ![alt](src)} amid other text) resolves through the theme's
 * {@link ImageResolver} to an inline image at line height, or at its own height when that is
 * smaller (aspect ratio preserved), falling back to its alt text (its source when the alt
 * text is empty) when the source cannot be resolved.</p>
 */
public final class InlineRenderer {

    /** An image resolver that resolves nothing — inline images then fall back to their alt text. */
    private static final ImageResolver NO_IMAGES = source -> Optional.empty();

    /** Inline-code chip corner radius, mirroring the engine's {@code RichText.code(...)} default. */
    private static final double CODE_CHIP_RADIUS = 3.0;
    /** Inline-code chip padding (vertical, horizontal), mirroring the engine default. */
    private static final DocumentInsets CODE_CHIP_PADDING = DocumentInsets.symmetric(1.0, 4.0);

    private final EmojiResolver emojiResolver;
    private final ImageResolver imageResolver;
    /** Whether typed Unicode emoji the emoji set holds are drawn as its glyphs. */
    private final boolean typedEmojiDrawn;

    /** Creates an inline renderer with no emoji or image resolver (shortcodes/images stay text). */
    public InlineRenderer() {
        this(EmojiResolver.none(), NO_IMAGES);
    }

    /**
     * Creates an inline renderer with an emoji resolver and no image resolver.
     *
     * @param emojiResolver resolves emoji shortcodes to inline images
     */
    public InlineRenderer(EmojiResolver emojiResolver) {
        this(emojiResolver, NO_IMAGES);
    }

    /**
     * Creates an inline renderer with an emoji and an image resolver.
     *
     * @param emojiResolver resolves emoji shortcodes to inline images
     * @param imageResolver resolves inline image sources ({@code ![alt](src)} amid text) to bytes
     */
    public InlineRenderer(EmojiResolver emojiResolver, ImageResolver imageResolver) {
        this(emojiResolver, imageResolver, true);
    }

    private InlineRenderer(EmojiResolver emojiResolver, ImageResolver imageResolver, boolean typedEmojiDrawn) {
        this.emojiResolver = emojiResolver == null ? EmojiResolver.none() : emojiResolver;
        this.imageResolver = imageResolver == null ? NO_IMAGES : imageResolver;
        this.typedEmojiDrawn = typedEmojiDrawn;
    }

    /**
     * Returns a renderer like this one that draws, or keeps as text, the Unicode emoji typed in
     * the text ({@code 🚀}, {@code ✅}, {@code 👩‍💻}).
     *
     * <p>Drawn (the default of every constructor), an emoji the optional
     * {@code graph-compose-emoji} artifact holds becomes that artifact's vector colour glyph,
     * which PDF and page-image output show and which copies from a PDF as the emoji itself; an
     * emoji the artifact lacks stays text. Kept as text, every typed emoji stays a character of
     * the text, for an output that draws emoji from text itself: Word draws them in a DOCX file
     * with its own emoji font, where a glyph would become a picture. The library's DOCX output
     * uses a renderer with drawing turned off.</p>
     *
     * <p>Either way the geometric emoji this renderer draws as vector shapes ({@code 🔴},
     * {@code ⭐}) stay shapes, and {@code :shortcode:} emoji resolve as before. A typed emoji
     * is drawn from the artifact only, never through the theme's {@link EmojiResolver}, which
     * resolves shortcodes. In-document link text made of emoji alone ({@code [🚀](#top)}) stays
     * text, so the link keeps its jump.</p>
     *
     * @param draw {@code true} to draw typed emoji the artifact holds, {@code false} to keep
     *             every typed emoji as text
     * @return a renderer with the same resolvers and this choice; this renderer if it already
     * makes it
     * @since 0.6.0
     */
    public InlineRenderer withTypedEmojiDrawn(boolean draw) {
        return draw == typedEmojiDrawn ? this : new InlineRenderer(emojiResolver, imageResolver, draw);
    }

    /**
     * The emoji set typed Unicode emoji are drawn from: the artifact's when this renderer draws
     * them, none when it keeps them as text. Block renderers that draw emoji themselves (code
     * blocks) use it too, so a whole document makes one choice.
     *
     * @return the finder
     */
    UnicodeEmoji typedEmoji() {
        return typedEmojiDrawn ? UnicodeEmoji.getDefault() : UnicodeEmoji.none();
    }

    /**
     * The image resolver this renderer was given, or {@code null} when it has none. The built-in
     * block image renderer draws through it too, so block and inline images resolve alike.
     *
     * @return the resolver, or {@code null}
     */
    ImageResolver imageResolverOrNull() {
        return imageResolver == NO_IMAGES ? null : imageResolver;
    }

    /**
     * Renders inline nodes into a new rich-text run list.
     *
     * @param nodes the inline nodes
     * @param base  the base style (font, size, colour) to decorate from
     * @return a populated {@link RichText}
     */
    public RichText render(List<InlineNode> nodes, InlineStyle base) {
        RichText rich = RichText.empty();
        appendInto(rich, nodes, base);
        return rich;
    }

    /**
     * Appends inline nodes into an existing rich-text builder (used to prefix a
     * list marker before the item content).
     *
     * @param rich  the builder to append into
     * @param nodes the inline nodes
     * @param base  the base style to decorate from
     */
    public void appendInto(RichText rich, List<InlineNode> nodes, InlineStyle base) {
        appendAll(rich, nodes, base, new Decor(base.baseBold(), base.baseItalic(), false, null));
    }

    /**
     * Flattens inline nodes to their plain text, dropping all styling — e.g. for a PDF
     * bookmark title or a table-of-contents entry.
     *
     * @param nodes the inline nodes
     * @return the concatenated plain text
     */
    public String plainText(List<InlineNode> nodes) {
        StringBuilder out = new StringBuilder();
        appendPlain(out, nodes);
        return out.toString();
    }

    private void appendPlain(StringBuilder out, List<InlineNode> nodes) {
        for (InlineNode node : nodes) {
            if (node instanceof TextRun text) {
                out.append(text.text());
            } else if (node instanceof CodeRun code) {
                out.append(code.text());
            } else if (node instanceof StrongRun strong) {
                appendPlain(out, strong.children());
            } else if (node instanceof EmphasisRun emphasis) {
                appendPlain(out, emphasis.children());
            } else if (node instanceof StrikethroughRun strike) {
                appendPlain(out, strike.children());
            } else if (node instanceof LinkRun link) {
                appendPlain(out, link.children().isEmpty()
                        ? List.of(new TextRun(link.url())) : link.children());
            } else if (node instanceof ImageRun image) {
                out.append(image.alt());
            } else if (node instanceof EmojiRun emoji) {
                out.append(':').append(emoji.shortcode()).append(':');
            } else if (node instanceof UnsupportedInlineRun unsupported) {
                out.append(unsupported.raw());
            } else if (node instanceof LineBreakRun) {
                out.append(' ');
            }
            // FootnoteRefRun is intentionally omitted — a [N] marker is noise in a title.
        }
    }

    private void appendAll(RichText rich, List<InlineNode> nodes, InlineStyle base, Decor decor) {
        for (InlineNode node : nodes) {
            append(rich, node, base, decor);
        }
    }

    private void append(RichText rich, InlineNode node, InlineStyle base, Decor decor) {
        if (node instanceof TextRun text) {
            emit(rich, text.text(), base, decor, false);
        } else if (node instanceof CodeRun code) {
            emit(rich, code.text(), base, decor, true);
        } else if (node instanceof StrongRun strong) {
            appendAll(rich, strong.children(), base, decor.withBold());
        } else if (node instanceof EmphasisRun emphasis) {
            appendAll(rich, emphasis.children(), base, decor.withItalic());
        } else if (node instanceof StrikethroughRun strike) {
            appendAll(rich, strike.children(), base, decor.withStrike());
        } else if (node instanceof LinkRun link) {
            List<InlineNode> children = link.children().isEmpty()
                    ? List.of(new TextRun(link.url()))
                    : link.children();
            appendAll(rich, children, base, decor.withLink(link.url()));
        } else if (node instanceof ImageRun image) {
            Optional<byte[]> bytes = imageResolver.resolve(image.source());
            if (bytes.isPresent() && bytes.get().length > 0) {
                appendInlineImage(rich, bytes.get(), base, decor, image.alt());
            } else {
                // Unresolved (or no resolver): fall back to the alt text rather than dropping
                // the image, or to its source when it has no alt text, as a block image does.
                emit(rich, image.alt().isEmpty() ? image.source() : image.alt(), base, decor, false);
            }
        } else if (node instanceof FootnoteRefRun ref) {
            emitFootnoteRef(rich, ref, base);
        } else if (node instanceof LineBreakRun lineBreak) {
            if (lineBreak.hard()) {
                emitHardBreak(rich, base, decor);
            } else {
                // A soft break is a space of the text around it: its size, face and any link.
                // RichText.space() would be an unstyled run at the engine's default paragraph
                // size, a wider space that also makes its line taller.
                emit(rich, " ", base, decor, false);
            }
        } else if (node instanceof EmojiRun emoji) {
            Optional<byte[]> image = emojiResolver.resolve(emoji.shortcode());
            if (image.isPresent() && image.get().length > 0) {
                // A theme-configured EmojiResolver stays the override seam: its image wins.
                double size = base.size();
                // Described as the vector glyph describes itself: the emoji character when the
                // emoji set knows the shortcode, else :shortcode: as the text fallback shows it.
                rich.image(DocumentImageData.fromBytes(image.get()), size, size,
                        InlineImageAlignment.CENTER, 0.0, linkOptionsOrNull(decor.linkUrl()),
                        emojiText(emoji.shortcode()));
            } else {
                SvgIcon glyph = EmojiLibrary.getDefault().find(emoji.shortcode()).orElse(null);
                if (glyph != null) {
                    // Vector colour glyph from the optional graph-compose-emoji artifact —
                    // crisp at any size, no user-supplied images. Like resolver images, the
                    // glyph carries only an absolute-URI link; inside a [..](#anchor) link the
                    // surrounding text keeps the jump but the glyph itself is not annotated.
                    rich.svgIcon(glyph, base.size(), InlineImageAlignment.CENTER, 0.0,
                            linkOptionsOrNull(decor.linkUrl()));
                } else {
                    // No image, no vector set (or unknown shortcode) — render the readable
                    // shortcode in the surrounding style, never a broken glyph.
                    emit(rich, ":" + emoji.shortcode() + ":", base, decor, false);
                }
            }
        } else if (node instanceof UnsupportedInlineRun unsupported) {
            // Surface unmodelled inline (e.g. raw HTML) literally, rather than dropping it.
            emit(rich, unsupported.raw(), base, decor, false);
        }
    }

    /**
     * Emits a resolved inline image at line height, or at its own height (one pixel to one
     * point) when that is smaller, so a small image is never enlarged; its aspect ratio is kept
     * (so a wide badge stays wide), and it carries any surrounding link annotation. If the size
     * cannot be read from the bytes, it falls back to a square box at line height. Its alt text
     * becomes the picture's description in the DOCX; empty means none.
     */
    private void appendInlineImage(RichText rich, byte[] data, InlineStyle base, Decor decor, String alt) {
        double height = base.size();
        double width = height;
        double[] size = pixelSize(data);
        if (size != null) {
            height = Math.min(height, size[1]);
            width = height * size[0] / size[1];
        }
        rich.image(DocumentImageData.fromBytes(data), width, height,
                InlineImageAlignment.CENTER, 0.0, linkOptionsOrNull(decor.linkUrl()), alt);
    }

    /**
     * The text an emoji shortcode stands for: its emoji character when the emoji set on the
     * classpath knows the shortcode, else {@code :shortcode:} as written.
     */
    private static String emojiText(String shortcode) {
        return EmojiLibrary.getDefault().find(shortcode)
                .map(SvgIcon::text)
                .filter(text -> text != null && !text.isBlank())
                .orElse(":" + shortcode + ":");
    }

    /**
     * The size of a picture in pixels, {@code {width, height}}, read from its header without
     * decoding it, or {@code null} when no image reader reads it (an SVG, say) or a side is zero.
     */
    static double[] pixelSize(byte[] data) {
        try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(data))) {
            Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);
            if (readers == null || !readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(in, true, true);
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);
                return width > 0 && height > 0 ? new double[]{width, height} : null;
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException unreadable) {
            return null;
        }
    }

    private void emit(RichText rich, String text, InlineStyle base, Decor decor, boolean code) {
        if (text.isEmpty()) {
            return;
        }
        FontFamily family = code ? base.codeFamily() : base.family();
        double size = code ? base.codeSize() : base.size();
        // Always pass the base family font and let DocumentTextDecoration select bold/italic:
        // GraphCompose 2.5+ normalises base-14 face aliases (HELVETICA_BOLD, …) to the family
        // and logs a WARN when a face alias is passed directly.
        FontName fontName = family.resolve(false, false);

        if (decor.linkUrl() != null) {
            String url = decor.linkUrl();
            DocumentTextDecoration decoration = base.underlineLinks()
                    ? DocumentTextDecoration.UNDERLINE
                    : textDecoration(decor);
            DocumentTextStyle linkStyle = DocumentTextStyle.builder()
                    .fontName(fontName)
                    .size(size)
                    .color(base.linkColor())
                    .decoration(decoration)
                    .build();
            DocumentLinkOptions options = linkOptionsOrNull(url);
            String anchor = internalAnchor(url);
            // A drawn emoji takes no in-document jump, so a [🚀](#top) link of emoji alone stays
            // text: keeping the link matters more than the glyph (the '?' is reported).
            boolean jumpNeedsWords = anchor != null && options == null
                    && EmojiShapes.drawsAll(text, typedEmoji());
            if (!code && !jumpNeedsWords && EmojiShapes.contains(text, typedEmoji())) {
                // An emoji inside link text must still be drawn (not a missing glyph); the
                // surrounding words keep the link, an in-document jump included.
                EmojiShapes.append(rich, text, linkStyle, size, options,
                        options == null ? anchor : null, typedEmoji());
            } else if (anchor != null) {
                // [text](#heading): a native in-document jump to the heading's anchor.
                rich.linkTo(text, linkStyle, anchor);
            } else if (options != null) {
                rich.with(text, linkStyle, options);
            } else {
                // Relative / schemeless / unresolvable-anchor href: the engine only annotates
                // absolute-URI or known-anchor links, so render link-styled text without an
                // annotation rather than crash.
                rich.style(text, linkStyle);
            }
            return;
        }

        DocumentColor color = code ? base.codeColor() : base.color();
        DocumentTextDecoration decoration = textDecoration(decor);
        DocumentTextStyle style = DocumentTextStyle.builder()
                .fontName(fontName)
                .size(size)
                .color(color)
                .decoration(decoration)
                .build();
        if (EmojiShapes.contains(text, typedEmoji())) {
            // Emoji have no glyph in PDF fonts and would render as "?": geometric ones (🔴 🟩 ⭐ …)
            // become native inline vector shapes, the others the emoji set holds (🚀 ✅ ⚠️ …) its
            // vector glyphs — in inline code too (the chip background can't host a shape, so an
            // emoji-bearing code span forgoes the chip rather than a "?").
            EmojiShapes.append(rich, text, style, size, typedEmoji());
        } else if (code && base.codeBackground() != null) {
            // Inline code sits on a rounded, padded chip (the GitHub `code` look). The null guard is
            // for a hand-built InlineStyle with no chip colour (theme-derived styles always set one).
            rich.highlight(text, style, base.codeBackground(), CODE_CHIP_RADIUS, CODE_CHIP_PADDING);
        } else {
            rich.style(text, style);
        }
    }

    /**
     * Emits a hard line break as a {@code "\n"} run in the face and size of the text around it,
     * so the run that holds a DOCX {@code w:br} names the block's font and size, not the engine's
     * default ({@code RichText.plain} falls back to the block's own text style, which most blocks
     * leave unset, and then to the engine's Helvetica at 14 pt in every theme). It is bold or
     * italic exactly when the text beside it is (struck text and underlined links are neither,
     * as {@link #emit} writes them), and never carries a link, a strikethrough, an underline or
     * an inline-code chip: it draws nothing, so nothing of those may be drawn or recorded for it.
     */
    private static void emitHardBreak(RichText rich, InlineStyle base, Decor decor) {
        DocumentTextDecoration decoration = decor.linkUrl() != null && base.underlineLinks()
                ? DocumentTextDecoration.UNDERLINE
                : textDecoration(decor);
        if (decoration == DocumentTextDecoration.UNDERLINE || decoration == DocumentTextDecoration.STRIKETHROUGH) {
            decoration = DocumentTextDecoration.DEFAULT;
        }
        DocumentTextStyle style = DocumentTextStyle.builder()
                .fontName(base.family().resolve(false, false))
                .size(base.size())
                .color(base.color())
                .decoration(decoration)
                .build();
        rich.style("\n", style);
    }

    /**
     * Picks the GraphCompose decoration for a run. Both PDF and semantic backends (such as DOCX)
     * resolve bold/italic faces from {@link DocumentTextDecoration}; because the engine models it
     * as a single enum, {@code STRIKETHROUGH} takes precedence over bold/italic when combined.
     */
    private static DocumentTextDecoration textDecoration(Decor decor) {
        if (decor.strike()) {
            return DocumentTextDecoration.STRIKETHROUGH;
        }
        if (decor.bold() && decor.italic()) {
            return DocumentTextDecoration.BOLD_ITALIC;
        }
        if (decor.bold()) {
            return DocumentTextDecoration.BOLD;
        }
        if (decor.italic()) {
            return DocumentTextDecoration.ITALIC;
        }
        return DocumentTextDecoration.DEFAULT;
    }

    /**
     * The anchor name for an in-document link href, or {@code null} if {@code url} is not a
     * usable {@code #fragment}. The fragment's percent escapes are decoded, as a browser does,
     * and it is then slugified the same way headings are, so {@code #my-heading},
     * {@code #My Heading} and {@code #%D0%BF...} written for a Cyrillic heading resolve to the
     * heading's anchor.
     */
    private static String internalAnchor(String url) {
        if (url == null || url.length() < 2 || url.charAt(0) != '#') {
            return null;
        }
        String slug = Slugs.slugify(Slugs.decodeFragment(url.substring(1)));
        return slug.isEmpty() ? null : slug;
    }

    /**
     * Link options for an absolute-URI target, or {@code null} for a relative / anchor /
     * schemeless href. {@code DocumentLinkOptions} rejects a schemeless URI (and the engine
     * only annotates absolute links), so a {@code null} here means "render styled text, no
     * annotation" instead of aborting the whole render.
     */
    private static DocumentLinkOptions linkOptionsOrNull(String url) {
        if (url == null || !hasScheme(url)) {
            return null;
        }
        try {
            return new DocumentLinkOptions(url);
        } catch (RuntimeException malformed) {
            return null; // scheme present but the URI is malformed — degrade to styled text
        }
    }

    /** Whether {@code url} begins with a URI scheme ({@code scheme:}), per RFC 3986. */
    private static boolean hasScheme(String url) {
        int colon = url.indexOf(':');
        if (colon <= 0) {
            return false;
        }
        for (int i = 0; i < colon; i++) {
            char c = url.charAt(i);
            boolean ok = i == 0
                    ? Character.isLetter(c)
                    : Character.isLetterOrDigit(c) || c == '+' || c == '.' || c == '-';
            if (!ok) {
                return false;
            }
        }
        return true;
    }

    /**
     * Emits a footnote reference as a small accent-coloured {@code [N]} on the baseline,
     * linked to the note's {@code fn-N} anchor so a click jumps to the definition.
     */
    private void emitFootnoteRef(RichText rich, FootnoteRefRun ref, InlineStyle base) {
        DocumentTextStyle style = DocumentTextStyle.builder()
                .fontName(base.family().resolve(false, false))
                .size(base.size() * 0.78)
                .color(base.linkColor())
                .decoration(DocumentTextDecoration.DEFAULT)
                .build();
        rich.linkTo("[" + ref.number() + "]", style, "fn-" + ref.number());
    }

    /** Accumulated inline decoration state as the tree is walked. */
    private record Decor(boolean bold, boolean italic, boolean strike, String linkUrl) {

        Decor withBold() {
            return new Decor(true, italic, strike, linkUrl);
        }

        Decor withItalic() {
            return new Decor(bold, true, strike, linkUrl);
        }

        Decor withStrike() {
            return new Decor(bold, italic, true, linkUrl);
        }

        Decor withLink(String url) {
            return new Decor(bold, italic, strike, url);
        }
    }
}
