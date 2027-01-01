package io.github.demchaav.markdown.diagnostics;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * Markdown the library does not render as the author meant. Most kinds are shown as their
 * source text instead, so every output keeps the text and nothing is lost. A footnote definition
 * not used ({@link UnsupportedKind#UNCITED_FOOTNOTE}: nothing cites it, or its label is defined
 * earlier) is left out of every output, as GitHub leaves it out, and this diagnostic is where
 * its text is kept.
 *
 * <p>{@code MarkdownComposer.render(...)} finds every such place. In the default mode
 * {@code Rendered.diagnostics()} lists them, in document order, unused footnote definitions
 * last; in strict mode {@code render} throws a {@link MarkdownDiagnosticsException} listing them
 * all.</p>
 *
 * <p>The line is where the place starts in the Markdown source. It is empty for a document
 * built as a model, which has no source.</p>
 *
 * @param kind what kind of content it is
 * @param raw  the source text as written: the HTML or the formula with its delimiters, the
 *             diagram code inside the fence, or the whole footnote definition from its
 *             {@code [^label]:}; a formula that runs over lines inside a quote or a list keeps
 *             the quote or indent markers of those lines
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
     * Describes the problem, for example {@code line 12: unsupported inline HTML kept as text: "<u>"},
     * or {@code line 30: footnote definition not used, not shown: "[^old]: An earlier note."}.
     *
     * @return the description
     */
    @Override
    public String message() {
        String where = line.isPresent() ? "line " + line.getAsInt() + ": " : "";
        return where + problem() + ": \"" + Texts.visible(Texts.oneLine(raw, 60)) + "\"";
    }

    private String problem() {
        return switch (kind) {
            case HTML_BLOCK -> "unsupported block HTML kept as text";
            case HTML_INLINE -> "unsupported inline HTML kept as text";
            case FORMULA -> "unsupported formula kept as text";
            case MERMAID -> "unsupported Mermaid diagram kept as text";
            case UNCITED_FOOTNOTE -> "footnote definition not used, not shown";
        };
    }
}
