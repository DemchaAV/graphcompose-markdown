package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.node.DocumentLinkOptions;
import com.demcha.compose.document.node.InlineImageAlignment;
import com.demcha.compose.document.node.InlineSvgRun;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentStroke;
import com.demcha.compose.document.style.DocumentTextStyle;
import com.demcha.compose.document.style.ShapeOutline;
import com.demcha.compose.document.svg.SvgIcon;

import java.util.HashMap;
import java.util.Map;

/**
 * Renders a curated set of <em>geometric</em> Unicode emoji — coloured circles, squares,
 * triangles, diamonds and stars — as native inline vector shapes, in the emoji's
 * conventional colour.
 *
 * <p>PDF fonts carry no colour-emoji glyphs, so a literal {@code 🔴} would otherwise come
 * out as a missing-glyph {@code "?"}. These shapes map cleanly onto the engine's inline
 * vector primitives ({@code RichText.dot/triangle/diamond/star/shape} — the same family as
 * the list bullets), so they render crisply at any size and recolour nothing (an emoji's
 * colour is intrinsic).</p>
 *
 * <p>Every other Unicode emoji ({@code 🚀}, {@code ✅}, {@code ⚠️}, {@code 👩‍💻} …) that the
 * optional {@code graph-compose-emoji} set holds is drawn as that set's vector colour glyph, the
 * same one {@code :rocket:} draws, found by {@link UnicodeEmoji} and appended through the public
 * {@link RichText#emoji(String, double)}. The glyph keeps the emoji as written as its text, so a
 * reader who copies it from the PDF gets the emoji back. An emoji the set lacks, or every emoji
 * when the set is not on the classpath, stays text: the PDF font draws {@code "?"} for it and the
 * document's diagnostics report it as a missing glyph. A caller that wants these emoji kept as
 * text (DOCX output, where Word draws them from the text) passes {@link UnicodeEmoji#none()};
 * the geometric shapes are drawn either way.</p>
 *
 * <p>Applied to flowing inline text <em>and</em> inside fenced code blocks: these emoji have no
 * glyph in any PDF font, so drawing the shape is strictly more faithful than the missing-glyph
 * {@code "?"} that "verbatim" code would otherwise produce. All other code text stays verbatim.</p>
 */
final class EmojiShapes {

    private enum Kind {CIRCLE, SQUARE, TRIANGLE, DIAMOND, STAR}

    /** One mappable emoji: its shape kind, fill, optional outline stroke colour, and size factor. */
    private record Glyph(Kind kind, DocumentColor fill, DocumentColor strokeColor, double scale) {
    }

    private static final Map<Integer, Glyph> GLYPHS = build();

    /** The lowest code point of {@link #GLYPHS}. */
    private static final int LOWEST_GLYPH = GLYPHS.keySet().stream().mapToInt(Integer::intValue).min().orElseThrow();

    private EmojiShapes() {
    }

    /**
     * @param text  the text
     * @param emoji the emoji set to draw Unicode emoji from
     * @return {@code true} if every character of {@code text} that is not white space is an
     * emoji this class draws, so drawing it would leave no words to carry a link
     */
    static boolean drawsAll(String text, UnicodeEmoji emoji) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (GLYPHS.containsKey(cp) || Character.isWhitespace(cp)) {
                i += Character.charCount(cp);
                continue;
            }
            UnicodeEmoji.Match match = emoji.match(text, i);
            if (match == null || !match.drawable()) {
                return false;
            }
            i = match.end();
        }
        return true;
    }

    /**
     * @param text  the text
     * @param emoji the emoji set to draw Unicode emoji from ({@link UnicodeEmoji#none()} to draw
     *              only the geometric shapes)
     * @return {@code true} if {@code text} contains at least one emoji this class draws: a
     * geometric shape, or an emoji {@code emoji} draws
     */
    static boolean contains(String text, UnicodeEmoji emoji) {
        return mayContain(text, emoji) && scan(text, emoji);
    }

    /**
     * The cheap check before {@link #scan}: whether {@code text} holds a code point that an emoji
     * this class draws can start with, a geometric shape's or the first of a sequence
     * {@code emoji} holds. Where it holds none, {@link #scan} finds nothing: both read the same
     * tables, and a match starts with one of those code points.
     */
    static boolean mayContain(String text, UnicodeEmoji emoji) {
        int lowest = Math.min(LOWEST_GLYPH, emoji.lowestStart());
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (cp >= lowest && (GLYPHS.containsKey(cp) || emoji.startsSequence(cp))) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    /** {@link #contains} without the check before it: a match tried at every code point. */
    static boolean scan(String text, UnicodeEmoji emoji) {
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            if (GLYPHS.containsKey(cp)) {
                return true;
            }
            UnicodeEmoji.Match match = emoji.match(text, i);
            if (match != null && match.drawable()) {
                return true;
            }
            i = match == null ? i + Character.charCount(cp) : match.end();
        }
        return false;
    }

    /**
     * Appends {@code text} to {@code rich}, replacing mappable geometric emoji with inline
     * vector shapes and the Unicode emoji {@code emoji} draws with its glyphs, both sized to
     * {@code emSize} points; runs of other characters keep {@code textStyle}.
     */
    static void append(RichText rich, String text, DocumentTextStyle textStyle, double emSize,
                       UnicodeEmoji emoji) {
        append(rich, text, textStyle, emSize, null, null, emoji);
    }

    /**
     * As {@link #append(RichText, String, DocumentTextStyle, double, UnicodeEmoji)}, but the plain-text runs
     * between emoji carry the link — {@code link} for an absolute URI, {@code anchor} for a jump
     * within the document — so an emoji typed inside link text is drawn while the surrounding
     * words stay a working link. A set glyph carries an absolute-URI link too; a geometric shape
     * carries none (the engine's inline shapes here take no annotation), and neither carries an
     * in-document jump (an inline SVG run takes no anchor through the public builder).
     *
     * @param link   the absolute-URI link of the text, or {@code null}
     * @param anchor the anchor the text jumps to, or {@code null}; used when {@code link} is null
     * @param emoji  the emoji set to draw Unicode emoji from
     */
    static void append(RichText rich, String text, DocumentTextStyle textStyle, double emSize,
                       DocumentLinkOptions link, String anchor, UnicodeEmoji emoji) {
        StringBuilder buf = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            Glyph glyph = GLYPHS.get(cp);
            if (glyph != null) {
                flush(rich, buf, textStyle, link, anchor);
                emit(rich, glyph, emSize);
                i += Character.charCount(cp);
                continue;
            }
            UnicodeEmoji.Match match = emoji.match(text, i);
            if (match == null) {
                buf.appendCodePoint(cp);
                i += Character.charCount(cp);
                continue;
            }
            SvgIcon icon = match.drawable() ? icon(match, emSize) : null;
            if (icon != null) {
                flush(rich, buf, textStyle, link, anchor);
                rich.svgIcon(icon, emSize, InlineImageAlignment.CENTER, 0.0, link);
            } else {
                buf.append(match.text()); // the set does not draw it: it stays text, reported
            }
            i = match.end();
        }
        flush(rich, buf, textStyle, link, anchor);
    }

    /**
     * The set's glyph for a match, through the public {@code RichText.emoji}, carrying the emoji
     * as written as its text; {@code null} when the engine cannot draw it (its builder then
     * falls back to the shortcode as plain text, which is not appended).
     */
    private static SvgIcon icon(UnicodeEmoji.Match match, double emSize) {
        RichText probe = RichText.empty().emoji(match.shortcode(), emSize);
        if (probe.runs().size() == 1 && probe.runs().get(0) instanceof InlineSvgRun svg) {
            return svg.icon().withText(match.text());
        }
        return null;
    }

    /** Emits the buffered plain text (as a link run if it has a link) and clears the buffer. */
    private static void flush(RichText rich, StringBuilder buf, DocumentTextStyle style,
                              DocumentLinkOptions link, String anchor) {
        if (buf.length() == 0) {
            return;
        }
        if (link != null) {
            rich.with(buf.toString(), style, link);
        } else if (anchor != null) {
            rich.linkTo(buf.toString(), style, anchor);
        } else {
            rich.style(buf.toString(), style);
        }
        buf.setLength(0);
    }

    private static void emit(RichText rich, Glyph g, double emSize) {
        double s = emSize * g.scale();
        DocumentStroke stroke = g.strokeColor() == null
                ? null : new DocumentStroke(g.strokeColor(), Math.max(0.4, s * 0.08));
        switch (g.kind()) {
            case CIRCLE -> {
                if (stroke != null) {
                    rich.dot(s, g.fill(), stroke);
                } else {
                    rich.dot(s, g.fill());
                }
            }
            case SQUARE -> rich.shape(new ShapeOutline.RoundedRectangle(s, s, s * 0.22),
                    g.fill(), stroke, InlineImageAlignment.CENTER, 0.0, null);
            case TRIANGLE -> rich.triangle(s, g.fill());
            case DIAMOND -> rich.diamond(s, g.fill());
            case STAR -> rich.star(s, g.fill());
        }
    }

    private static Map<Integer, Glyph> build() {
        Map<Integer, Glyph> m = new HashMap<>();
        // Coloured circles → dot. Colours follow the common (Twemoji-ish) emoji palette.
        circle(m, 0x1F534, 221, 46, 68);    // 🔴 red
        circle(m, 0x1F7E0, 244, 144, 12);   // 🟠 orange
        circle(m, 0x1F7E1, 253, 203, 88);   // 🟡 yellow
        circle(m, 0x1F7E2, 120, 177, 89);   // 🟢 green
        circle(m, 0x1F535, 85, 172, 238);   // 🔵 blue
        circle(m, 0x1F7E3, 170, 142, 214);  // 🟣 purple
        circle(m, 0x1F7E4, 193, 105, 79);   // 🟤 brown
        circle(m, 0x26AB, 49, 55, 61);      // ⚫ black
        m.put(0x26AA, new Glyph(Kind.CIRCLE, rgb(236, 237, 238), rgb(150, 153, 158), 0.82)); // ⚪ white
        // Coloured squares → rounded square.
        square(m, 0x1F7E5, 221, 46, 68);    // 🟥 red
        square(m, 0x1F7E7, 244, 144, 12);   // 🟧 orange
        square(m, 0x1F7E8, 253, 203, 88);   // 🟨 yellow
        square(m, 0x1F7E9, 120, 177, 89);   // 🟩 green
        square(m, 0x1F7E6, 85, 172, 238);   // 🟦 blue
        square(m, 0x1F7EA, 170, 142, 214);  // 🟪 purple
        square(m, 0x1F7EB, 193, 105, 79);   // 🟫 brown
        square(m, 0x2B1B, 49, 55, 61);      // ⬛ black
        m.put(0x2B1C, new Glyph(Kind.SQUARE, rgb(236, 237, 238), rgb(150, 153, 158), 0.80)); // ⬜ white
        // Triangle, diamonds, stars.
        m.put(0x1F53A, new Glyph(Kind.TRIANGLE, rgb(221, 46, 68), null, 0.95));  // 🔺 red triangle up
        m.put(0x1F536, new Glyph(Kind.DIAMOND, rgb(244, 144, 12), null, 1.0));   // 🔶 orange diamond
        m.put(0x1F537, new Glyph(Kind.DIAMOND, rgb(85, 172, 238), null, 1.0));   // 🔷 blue diamond
        m.put(0x1F538, new Glyph(Kind.DIAMOND, rgb(244, 144, 12), null, 0.7));   // 🔸 small orange diamond
        m.put(0x1F539, new Glyph(Kind.DIAMOND, rgb(85, 172, 238), null, 0.7));   // 🔹 small blue diamond
        m.put(0x2B50, new Glyph(Kind.STAR, rgb(255, 172, 51), null, 1.05));      // ⭐ star
        m.put(0x1F31F, new Glyph(Kind.STAR, rgb(255, 172, 51), null, 1.05));     // 🌟 glowing star
        return m;
    }

    private static void circle(Map<Integer, Glyph> m, int cp, int r, int g, int b) {
        m.put(cp, new Glyph(Kind.CIRCLE, rgb(r, g, b), null, 0.82));
    }

    private static void square(Map<Integer, Glyph> m, int cp, int r, int g, int b) {
        m.put(cp, new Glyph(Kind.SQUARE, rgb(r, g, b), null, 0.80));
    }

    private static DocumentColor rgb(int r, int g, int b) {
        return DocumentColor.rgb(r, g, b);
    }
}
