package io.github.demchaav.markdown.diagnostics;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * Markdown the library shows as its source text instead of rendering it.
 *
 * <p>The type is part of the diagnostics model; the composer does not report it through
 * {@code Rendered.diagnostics()} yet. Strict mode still refuses such content when
 * {@code MarkdownComposer.render(...)} runs, with an
 * {@link io.github.demchaav.markdown.composer.UnsupportedMarkdownException} naming the first
 * offender.</p>
 *
 * @param kind what kind of content it is
 * @param raw  the source text as written
 * @param line the 1-based source line, or empty when the parser does not give one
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
     * Describes the problem, for example {@code line 12: unsupported HTML_INLINE kept as text: "<u>"}.
     *
     * @return the description
     */
    @Override
    public String message() {
        String where = line.isPresent() ? "line " + line.getAsInt() + ": " : "";
        return where + "unsupported " + kind + " kept as text: \"" + Texts.visible(Texts.oneLine(raw, 60)) + "\"";
    }
}
