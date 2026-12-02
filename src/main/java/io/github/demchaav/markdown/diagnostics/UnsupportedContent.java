package io.github.demchaav.markdown.diagnostics;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * Markdown the library shows as its source text instead of rendering it: every output keeps the
 * text, so nothing is lost, but it is not rendered as the author meant.
 *
 * <p>{@code MarkdownComposer.render(...)} finds every such place. In the default mode
 * {@code Rendered.diagnostics()} lists them, in document order; in strict mode {@code render}
 * throws a {@link MarkdownDiagnosticsException} listing them all.</p>
 *
 * <p>The line is where the place starts in the Markdown source. It is empty for a document
 * built as a model, which has no source.</p>
 *
 * @param kind what kind of content it is
 * @param raw  the source text as written: the HTML or the formula with its delimiters, or the
 *             diagram code inside the fence; a formula that runs over lines inside a quote or
 *             a list keeps the quote or indent markers of those lines
 * @param line the 1-based source line, or empty when the source is not known
 */
public record UnsupportedContent(UnsupportedKind kind, String raw, OptionalInt line) implements MarkdownDiagnostic {

    /**
     * Validates the components.
     *
     * @throws NullPointerException if any component is {@code null}
     */
    public UnsupportedContent {
        Objects.requireNonNull(kind, "kind");
        Objects.requireNonNull(raw, "raw");
        Objects.requireNonNull(line, "line");
    }

    /**
     * Describes the problem, for example {@code line 12: unsupported inline HTML kept as text: "<u>"}.
     *
     * @return the description
     */
    @Override
    public String message() {
        String where = line.isPresent() ? "line " + line.getAsInt() + ": " : "";
        return where + "unsupported " + what() + " kept as text: \"" + Texts.visible(Texts.oneLine(raw, 60)) + "\"";
    }

    private String what() {
        return switch (kind) {
            case HTML_BLOCK -> "block HTML";
            case HTML_INLINE -> "inline HTML";
            case FORMULA -> "formula";
            case MERMAID -> "Mermaid diagram";
        };
    }
}
