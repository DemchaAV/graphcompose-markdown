package io.github.demchaav.markdown.render;

import java.io.ByteArrayOutputStream;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.util.Locale;

/**
 * GitHub-compatible heading slugs, used to turn a heading's text into a stable
 * anchor name and to resolve {@code [text](#fragment)} links against it.
 *
 * <p>The rule is GitHub's: lower-case the text, drop every character that is not a
 * letter, mark, number, connector punctuation (such as {@code _}), hyphen or space,
 * then turn each space ({@code U+0020}) into a hyphen; other whitespace, such as a
 * tab or a no-break space, is dropped. Spaces are not merged, so punctuation or a
 * symbol next to a space leaves its hyphen: {@code "## Install & Run"} is
 * {@code install--run} and {@code "## 🚀 Getting started"} is
 * {@code -getting-started}, as on GitHub. {@code "## My Heading!"} and a link to {@code "#My Heading"} both
 * resolve to {@code my-heading}. Per-document de-duplication (appending {@code -1},
 * {@code -2}, …) lives in {@link RenderState}, since it depends on document order.</p>
 */
final class Slugs {

    private Slugs() {
    }

    /**
     * Slugifies a fragment of text the way GitHub anchors headings.
     *
     * @param text the source text (a heading's plain text, or a link fragment)
     * @return the slug, possibly empty if the text had no slug-able characters
     */
    static String slugify(String text) {
        if (text == null) {
            return "";
        }
        String lower = text.strip().toLowerCase(Locale.ROOT);
        StringBuilder out = new StringBuilder(lower.length());
        lower.codePoints().forEach(c -> {
            if (c == ' ') {
                out.append('-');
            } else if (c == '-' || kept(c)) {
                out.appendCodePoint(c);
            }
        });
        return out.toString();
    }

    /**
     * Decodes the percent escapes of a link fragment as UTF-8, the way a browser reads
     * {@code #%D0%BF%D1%80} before it looks for the heading. A fragment whose escapes are
     * not well-formed UTF-8 is returned as it is.
     *
     * @param fragment a link fragment, without its {@code #}
     * @return the decoded fragment
     */
    static String decodeFragment(String fragment) {
        if (fragment.indexOf('%') < 0) {
            return fragment;
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(fragment.length());
        int i = 0;
        while (i < fragment.length()) {
            char c = fragment.charAt(i);
            if (c == '%' && i + 2 < fragment.length() && hex(fragment.charAt(i + 1)) >= 0
                    && hex(fragment.charAt(i + 2)) >= 0) {
                bytes.write(hex(fragment.charAt(i + 1)) * 16 + hex(fragment.charAt(i + 2)));
                i += 3;
            } else {
                int cp = fragment.codePointAt(i);
                byte[] raw = new String(Character.toChars(cp)).getBytes(StandardCharsets.UTF_8);
                bytes.write(raw, 0, raw.length);
                i += Character.charCount(cp);
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray()))
                    .toString();
        } catch (CharacterCodingException notUtf8) {
            return fragment;
        }
    }

    private static int hex(char c) {
        return Character.digit(c, 16);
    }

    /** Whether GitHub keeps {@code c} in a slug: a letter, mark, number or connector punctuation. */
    private static boolean kept(int c) {
        return switch (Character.getType(c)) {
            case Character.UPPERCASE_LETTER, Character.LOWERCASE_LETTER, Character.TITLECASE_LETTER,
                 Character.MODIFIER_LETTER, Character.OTHER_LETTER,
                 Character.NON_SPACING_MARK, Character.ENCLOSING_MARK, Character.COMBINING_SPACING_MARK,
                 Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER,
                 Character.CONNECTOR_PUNCTUATION -> true;
            default -> false;
        };
    }
}
