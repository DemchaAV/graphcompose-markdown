package io.github.demchaav.markdown.diagnostics;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * An image the outputs cannot show: the theme's image resolver gives no bytes for its source
 * (a missing file, a path outside a sandboxed resolver's folder, a remote address the resolver
 * does not fetch), or the bytes are not a picture the outputs can draw (a damaged file, or a
 * format such as SVG or WebP). Every output shows the alt text in its place, or the source when
 * the alt text is empty.
 *
 * <p>A {@code :shortcode:} emoji is reported the same way when the theme's emoji resolver gives
 * bytes for it that are empty or not a picture the outputs can draw: the source is the shortcode
 * the resolver was asked for ({@code rocket}), and the alt text is the shortcode as written
 * ({@code :rocket:}). Every output then shows the emoji as it shows one the resolver lacks: the
 * glyph of the optional {@code graph-compose-emoji} set when that set holds it, else the
 * {@code :shortcode:} text. An emoji the resolver gives nothing for is not reported.</p>
 *
 * <p>{@code MarkdownComposer.render(...)} resolves every image once to find these, block and
 * inline images alike, and every emoji shortcode once. In the default mode
 * {@code Rendered.diagnostics()} lists them, in document order; in strict mode {@code render}
 * throws a {@link MarkdownDiagnosticsException} listing them, so no output is ever written.</p>
 *
 * <p>The line is where the image or emoji stands in the Markdown source. It is empty for a
 * document built as a model, which has no source.</p>
 *
 * @param source the image source as the document gives it ({@code ![alt](source)}), or an
 *               emoji's shortcode without colons
 * @param alt    the alt text, empty when the image has none; for an emoji, its {@code :shortcode:}
 * @param line   the 1-based source line, or empty when the source is not known
 */
public record UnavailableImage(String source, String alt, OptionalInt line) implements MarkdownDiagnostic {

    /**
     * Validates the components.
     *
     * @throws NullPointerException if any component is {@code null}
     */
    public UnavailableImage {
        Objects.requireNonNull(source, "source");
        Objects.requireNonNull(alt, "alt");
        Objects.requireNonNull(line, "line");
    }

    /**
     * Describes the problem, for example {@code line 7: image not shown: diagram.png (alt text kept)};
     * for an image without alt text, {@code image not shown: diagram.png (no alt text, the source
     * is shown)}.
     *
     * <p>An emoji reads {@code line 3: emoji image not shown: rocket (shown as the emoji or as
     * :rocket: text)}: the record cannot tell whether the emoji set's glyph or the text stands in
     * its place, so the message names both. A record reads as an emoji when its alt text is its
     * source, not empty, between colons, which is how an emoji is reported. An image written
     * that way, such as {@code ![:rocket:](rocket)} or {@code ![:a.png:](a.png)}, reads as an
     * emoji too; the document shows its alt text, {@code :rocket:} or {@code :a.png:}, so the
     * text half of the message still holds. Any image whose alt text is not its source between
     * colons reads as above, whatever its source looks like.</p>
     *
     * @return the description
     */
    @Override
    public String message() {
        String where = line.isPresent() ? "line " + line.getAsInt() + ": " : "";
        String shown = Texts.visible(Texts.oneLine(source, 60));
        if (!source.isEmpty() && alt.equals(":" + source + ":")) {
            return where + "emoji image not shown: " + shown
                    + " (shown as the emoji or as :" + shown + ": text)";
        }
        String kept = alt.isEmpty() ? "no alt text, the source is shown" : "alt text kept";
        return where + "image not shown: " + shown + " (" + kept + ")";
    }
}
