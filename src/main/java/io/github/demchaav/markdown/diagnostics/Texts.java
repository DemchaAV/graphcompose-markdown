package io.github.demchaav.markdown.diagnostics;

import java.util.Locale;

/** Formatting shared by the diagnostic messages. */
final class Texts {

    private Texts() {
    }

    /** {@code U+0416 'Ж'}, or just {@code U+0009} for a character that does not show. */
    static String describe(int codePoint) {
        String hex = codePointName(codePoint);
        return shows(codePoint) ? hex + " '" + Character.toString(codePoint) + "'" : hex;
    }

    /** {@code (1 time)} or {@code (n times)}. */
    static String times(int occurrences) {
        return occurrences == 1 ? "(1 time)" : "(" + occurrences + " times)";
    }

    /**
     * The text with every character that does not show written as {@code <U+XXXX>}; ordinary
     * and no-break spaces stay spaces (code blocks are built with no-break spaces).
     */
    static String visible(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(cp -> {
            if (cp == ' ' || cp == 0x00A0 || cp == 0x202F) {
                out.append(' ');
            } else if (shows(cp)) {
                out.appendCodePoint(cp);
            } else {
                out.append('<').append(codePointName(cp)).append('>');
            }
        });
        return out.toString();
    }

    /** The text stripped, on one line, cut to {@code max} code points; a pair is never split. */
    static String oneLine(String text, int max) {
        String line = text.strip().replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ');
        if (line.codePointCount(0, line.length()) <= max) {
            return line;
        }
        return line.substring(0, line.offsetByCodePoints(0, max - 3)) + "...";
    }

    private static String codePointName(int codePoint) {
        return String.format(Locale.ROOT, "U+%04X", codePoint);
    }

    private static boolean shows(int codePoint) {
        if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)) {
            return false;
        }
        int type = Character.getType(codePoint);
        return type != Character.CONTROL && type != Character.FORMAT && type != Character.PRIVATE_USE
                && type != Character.SURROGATE && type != Character.UNASSIGNED;
    }
}
