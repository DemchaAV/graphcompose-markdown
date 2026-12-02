package io.github.demchaav.markdown.diagnostics;

/** What kind of Markdown an {@link UnsupportedContent} diagnostic reports. */
public enum UnsupportedKind {

    /** A raw HTML block. */
    HTML_BLOCK,

    /** Inline HTML the library does not model. */
    HTML_INLINE,

    /** A math formula ({@code $...$} or {@code $$...$$}). */
    FORMULA,

    /** A Mermaid diagram in a fenced code block. */
    MERMAID
}
