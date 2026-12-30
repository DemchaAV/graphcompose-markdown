package io.github.demchaav.markdown.diagnostics;

import io.github.demchaav.markdown.composer.UnsupportedMarkdownException;

import java.util.List;

/**
 * Thrown in strict mode when a document would not keep its content as written:
 * <ul>
 *   <li>by {@code MarkdownComposer.render(...)}, when the document holds content the library
 *       shows as its source ({@link UnsupportedContent}) or an image it cannot show
 *       ({@link UnavailableImage}); every such place is listed;</li>
 *   <li>by an output that would lose characters: PDF and page-image output when a character has
 *       no glyph or is removed, DOCX output when a character is removed. It is thrown before the
 *       first byte is written, so no output file is created;</li>
 *   <li>by PDF and page-image output, when content runs past the bottom edge of a page and would
 *       be cut off ({@link ClippedContent}); it is thrown before anything is written too;</li>
 *   <li>by DOCX output, when the document cannot be laid out on pages and the DOCX would be
 *       written without page layout ({@link DocxLayoutSkipped}); it is thrown before anything is
 *       written too.</li>
 * </ul>
 *
 * <p>It extends {@link UnsupportedMarkdownException}, so code that already catches that keeps
 * working; {@link #diagnostics()} gives every problem found.</p>
 */
public class MarkdownDiagnosticsException extends UnsupportedMarkdownException {

    private static final long serialVersionUID = 1L;

    /** At most this many diagnostics are listed in the exception message. */
    private static final int MESSAGE_LIMIT = 20;

    /** An immutable list, which is serializable. */
    @SuppressWarnings("serial")
    private final List<MarkdownDiagnostic> diagnostics;

    /**
     * Creates the exception.
     *
     * @param diagnostics the problems found; must not be {@code null} or empty
     * @throws NullPointerException     if {@code diagnostics} or an element is {@code null}
     * @throws IllegalArgumentException if {@code diagnostics} is empty
     */
    public MarkdownDiagnosticsException(List<? extends MarkdownDiagnostic> diagnostics) {
        super(summary(requireNotEmpty(List.copyOf(diagnostics))));
        this.diagnostics = List.copyOf(diagnostics);
    }

    private static List<MarkdownDiagnostic> requireNotEmpty(List<MarkdownDiagnostic> diagnostics) {
        if (diagnostics.isEmpty()) {
            throw new IllegalArgumentException("diagnostics must not be empty");
        }
        return diagnostics;
    }

    /**
     * Every problem found, in document order.
     *
     * @return an immutable, non-empty list
     */
    public List<MarkdownDiagnostic> diagnostics() {
        return diagnostics;
    }

    private static String summary(List<MarkdownDiagnostic> diagnostics) {
        StringBuilder message = new StringBuilder("strict mode: ").append(diagnostics.size())
                .append(diagnostics.size() == 1 ? " problem" : " problems");
        diagnostics.stream().limit(MESSAGE_LIMIT).forEach(d -> message.append('\n').append(d.message()));
        if (diagnostics.size() > MESSAGE_LIMIT) {
            message.append('\n').append("… and ").append(diagnostics.size() - MESSAGE_LIMIT).append(" more");
        }
        return message.toString();
    }
}
