package io.github.demchaav.markdown.lists;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.render.ListRenderer;
import io.github.demchaav.markdown.theme.MarkdownTheme;

import java.awt.image.BufferedImage;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

/**
 * Renders a document with the library's own list renderer, or with one whose engine lists are
 * off: a theme whose list renderer is built through the renderer's package-private constructor,
 * reached by reflection from this package. With engine lists off every list takes the
 * one-item-list route in every output, the route the library had before engine lists (that
 * route's code is unchanged).
 */
final class ListRoutes {

    /**
     * What differs between two writes of the same PDF: the file identifier and the dates. Both
     * are written as text in the trailer and the information dictionary.
     */
    private static final Pattern VOLATILE = Pattern.compile(
            "/ID\\s*\\[\\s*<[0-9A-Fa-f]*>\\s*<[0-9A-Fa-f]*>\\s*\\]|/(CreationDate|ModDate)\\s*\\([^)]*\\)");

    private ListRoutes() {
    }

    /** {@code theme} with its list renderer taking the one-item-list route for every list. */
    static MarkdownTheme before(MarkdownTheme theme) {
        try {
            Constructor<ListRenderer> constructor = ListRenderer.class.getDeclaredConstructor(boolean.class);
            constructor.setAccessible(true);
            return MarkdownTheme.builder(theme).renderer(ListNode.class, constructor.newInstance(false)).build();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    static MarkdownComposer.Rendered render(MarkdownTheme theme, String markdown) {
        return MarkdownComposer.builder().theme(theme).customBlocks(true).build().render(markdown);
    }

    /** The PDF of the one-item-list route, as before engine lists. */
    static byte[] pdfBefore(MarkdownTheme theme, String markdown) {
        return render(before(theme), markdown).toPdfBytes();
    }

    static byte[] pdf(MarkdownTheme theme, String markdown) {
        return render(theme, markdown).toPdfBytes();
    }

    static byte[] docx(MarkdownTheme theme, String markdown) {
        return render(theme, markdown).toDocxBytes();
    }

    static byte[] docxBefore(MarkdownTheme theme, String markdown) {
        return render(before(theme), markdown).toDocxBytes();
    }

    /** Whether two PDFs are the same bytes once their identifiers and dates are set aside. */
    static boolean samePdf(byte[] one, byte[] other) {
        return stable(one).equals(stable(other));
    }

    private static String stable(byte[] pdf) {
        return VOLATILE.matcher(new String(pdf, StandardCharsets.ISO_8859_1)).replaceAll("");
    }

    static boolean samePixels(BufferedImage one, BufferedImage other) {
        if (one.getWidth() != other.getWidth() || one.getHeight() != other.getHeight()) {
            return false;
        }
        for (int y = 0; y < one.getHeight(); y++) {
            for (int x = 0; x < one.getWidth(); x++) {
                if (one.getRGB(x, y) != other.getRGB(x, y)) {
                    return false;
                }
            }
        }
        return true;
    }
}
