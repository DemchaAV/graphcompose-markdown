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
 * <p>{@code MarkdownComposer.render(...)} resolves every image once to find these, block and
 * inline images alike. In the default mode {@code Rendered.diagnostics()} lists them, in
 * document order; in strict mode {@code render} throws a {@link MarkdownDiagnosticsException}
 * listing them, so no output is ever written.</p>
 *
 * <p>The line is where the image stands in the Markdown source. It is empty for a document
 * built as a model, which has no source.</p>
 *
 * @param source the image source as the document gives it ({@code ![alt](source)})
 * @param alt    the alt text, empty when the image has none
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
     * @return the description
     */
    @Override
    public String message() {
        String where = line.isPresent() ? "line " + line.getAsInt() + ": " : "";
        String kept = alt.isEmpty() ? "no alt text, the source is shown" : "alt text kept";
        return where + "image not shown: " + Texts.visible(Texts.oneLine(source, 60)) + " (" + kept + ")";
    }
}
