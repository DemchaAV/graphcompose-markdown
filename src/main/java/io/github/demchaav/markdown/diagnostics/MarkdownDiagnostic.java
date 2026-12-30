package io.github.demchaav.markdown.diagnostics;

import java.util.OptionalInt;

/**
 * One problem found in a rendered Markdown document: content the output cannot keep as written.
 *
 * <p>Read them from {@code MarkdownComposer.Rendered.diagnostics()}. In strict mode the outputs
 * that would lose the content throw a {@link MarkdownDiagnosticsException} carrying the same
 * diagnostics instead of writing anything.</p>
 *
 * <ul>
 *   <li>{@link MissingGlyph}: the PDF font has no glyph for a character, so the PDF and page
 *       images draw {@code '?'} in its place;</li>
 *   <li>{@link RemovedCharacter}: a character the renderer drops from the output without a
 *       trace (a private-use or unassigned code point, a tab or another control character);</li>
 *   <li>{@link UnsupportedContent}: Markdown the library shows as its source text instead of
 *       rendering it;</li>
 *   <li>{@link UnavailableImage}: an image the outputs cannot show, so they show its alt text
 *       instead; also a {@code :shortcode:} emoji whose image bytes cannot be shown, which the
 *       outputs show as they show an emoji the emoji resolver lacks;</li>
 *   <li>{@link DocxLayoutSkipped}: a DOCX written without page layout, because the document
 *       cannot be laid out on pages, so Word breaks the pages without the layout's page-break
 *       hints and the page background is left out; only DOCX output reports it;</li>
 *   <li>{@link ClippedContent}: content that runs past the bottom edge of a page, such as a table
 *       row taller than a page, which the PDF and page images cut off; DOCX keeps it.</li>
 * </ul>
 *
 * <p>The hierarchy is sealed and may grow in a later release: a {@code switch} over it should
 * keep a {@code default} branch.</p>
 */
public sealed interface MarkdownDiagnostic
        permits MissingGlyph, RemovedCharacter, UnsupportedContent, UnavailableImage, DocxLayoutSkipped,
        ClippedContent {

    /**
     * A one-line, human-readable description of the problem.
     *
     * @return the description, never {@code null}
     */
    String message();

    /**
     * The 1-based line of the Markdown source the problem comes from, when it is known.
     *
     * @return the source line, or empty when the location is not known
     */
    OptionalInt line();
}
