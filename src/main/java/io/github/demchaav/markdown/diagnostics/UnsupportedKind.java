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
    MERMAID,

    /**
     * A footnote definition no output shows. It covers two cases: a definition no
     * {@code [^label]} reference anywhere in the text uses, and a later definition of a label
     * already defined, since only the first definition of a label in source order, at any depth,
     * is shown (with {@code :::} blocks, the first the blocks' own reading finds). Both read
     * {@code footnote definition not used, not shown} in {@link UnsupportedContent#message()};
     * the kind keeps its older name. The output does not change: it leaves the note out, as
     * GitHub does. A reference counts wherever it stands, so a definition cited only by its own
     * text, by an image's alt text or by the text of a definition not shown (uncited, or a later
     * definition of its label) is shown, and not reported. A
     * reference counts only where it finds its definition: one inside a {@code :::} block that
     * follows an open HTML block such as {@code <div>} is read with that HTML block when the
     * whole text is read, so no reference finds it, and it is reported though one names it.
     *
     * <p>{@link UnsupportedContent#raw()} is the definition as written, from {@code [^label]:}
     * to its last line, and {@link UnsupportedContent#line()} the line it starts on. These come
     * after every other unsupported place, in source order. A model passed to
     * {@code render(MarkdownDocument)} shows every definition it holds, so it never has this
     * kind. As for every {@link UnsupportedContent}, strict mode refuses a document that has
     * one.</p>
     *
     * <p>A {@code switch} over this enum that names every constant needs a case for this
     * one.</p>
     */
    UNCITED_FOOTNOTE
}
