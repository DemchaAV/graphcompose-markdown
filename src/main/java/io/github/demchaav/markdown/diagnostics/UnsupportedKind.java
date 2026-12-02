package io.github.demchaav.markdown.diagnostics;

/** What kind of Markdown an {@link UnsupportedContent} diagnostic reports. */
public enum UnsupportedKind {

    /**
     * A raw HTML block or an HTML comment on its own lines, shown as its source. A Flexmark tree
     * parsed with other extensions and passed to {@code render(Document)} can hold other blocks
     * the library does not model; they are shown as source and reported as this kind too.
     */
    HTML_BLOCK,

    /**
     * Inline HTML the library does not model (a tag such as {@code <u>}, an inline comment).
     * Other unmodelled inline syntax from a Flexmark tree parsed with other extensions is
     * reported as this kind too.
     */
    HTML_INLINE,

    /**
     * A math formula: {@code $...$} inline or {@code $$...$$}, shown as its source. An escaped
     * {@code \$}, a dollar inside code, and a money amount such as {@code $5 and $10} are not
     * formulas. The rule is Pandoc's, so prose such as {@code $HOME/$USER} reads as a formula
     * ({@code $HOME/$}); escape the dollar or put the text in code to keep it plain.
     */
    FORMULA,

    /** A Mermaid diagram: a fenced code block whose language is {@code mermaid}, shown as code. */
    MERMAID
}
