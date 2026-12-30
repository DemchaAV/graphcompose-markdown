package io.github.demchaav.markdown.diagnostics;

import java.util.Objects;
import java.util.OptionalInt;

/**
 * A DOCX written without page layout: GraphCompose could not lay the document out on pages, so
 * it wrote the DOCX from the document's structure alone. Word then breaks the pages itself
 * without the page-break hints the layout sets: a heading is no longer kept with the text after
 * it, and a table row is no longer kept whole on one page. What only the layout carries is left
 * out too: the theme's page background (so a dark theme's light text stands on a white page),
 * drawn shapes, and the line heights and column widths the layout measured.
 *
 * <p>This happens, for instance, when a table header row is taller than a page: the header repeats
 * on every page the table continues on, so it cannot fit. PDF and page-image output fail on such a
 * document; the DOCX is still written. A body row taller than a page is laid out, on a page of its
 * own, so it does not cause this; the PDF cuts its end instead ({@link ClippedContent}).</p>
 *
 * <p>Only DOCX output finds it, just before it writes, through the same layout the export uses.
 * In the default mode the DOCX is written and the diagnostic is listed by
 * {@code Rendered.diagnostics()} from then on; in strict mode the DOCX output throws a
 * {@link MarkdownDiagnosticsException} instead and writes nothing. A document that lays out, and
 * a document only ever written to PDF or page images, never reports it.</p>
 *
 * <p>The reason is the text GraphCompose gives for the failure (the exception's message, or its
 * class name when it has none). It is meant for a person to read: its wording is not a contract
 * and may change with the GraphCompose version. The source line is never known, so
 * {@link #line()} is always empty.</p>
 *
 * @param reason why the document could not be laid out, as GraphCompose words it
 */
public record DocxLayoutSkipped(String reason) implements MarkdownDiagnostic {

    /** The longest reason the message quotes, in code points. */
    private static final int REASON_LIMIT = 80;

    /**
     * Validates the component.
     *
     * @throws NullPointerException if {@code reason} is {@code null}
     */
    public DocxLayoutSkipped {
        Objects.requireNonNull(reason, "reason");
    }

    /**
     * Describes the problem, for example {@code DOCX written without page layout: Node
     * 'ContainerNode[0]/Body[0]/TableNode[2]' requires outer height 2981.52498...; Word breaks the
     * pages itself, so a heading can end a page and a table row can split}. The reason is put on
     * one line and cut to 80 characters.
     *
     * @return the description
     */
    @Override
    public String message() {
        return "DOCX written without page layout: " + Texts.visible(Texts.oneLine(reason, REASON_LIMIT))
                + "; Word breaks the pages itself, so a heading can end a page and a table row can split";
    }

    /**
     * Always empty: GraphCompose does not say which part of the source it could not lay out.
     *
     * @return an empty line
     */
    @Override
    public OptionalInt line() {
        return OptionalInt.empty();
    }
}
