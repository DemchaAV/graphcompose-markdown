package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.RichText;

import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.Set;

/**
 * Finds the Unicode emoji in a text that the optional {@code graph-compose-emoji} set can draw,
 * and names each by the shortcode the engine draws it under.
 *
 * <p>The set ships its index as a classpath resource, {@value #INDEX}: one line per shortcode,
 * {@code shortcode=codepoints}, the codepoints in lowercase hex joined by {@code '-'} and without
 * U+FE0F ({@code rocket=1f680}, {@code woman_technologist=1f469-200d-1f4bb}). This class reads
 * that index the other way round, from codepoints to a shortcode, so a {@code 🚀} typed in the
 * text reaches the same vector glyph as {@code :rocket:} through the public
 * {@link RichText#emoji(String, double)}. Without the set on the classpath the index is empty and
 * nothing matches: the emoji stays text.</p>
 *
 * <p>The rules, from Unicode's emoji specification (UTS #51):</p>
 * <ul>
 *   <li>The longest sequence the set holds wins, so a ZWJ sequence such as {@code 👩‍💻} is one
 *       glyph, not a woman and a laptop. U+FE0F inside or after a sequence belongs to it.</li>
 *   <li>A character whose default presentation is text ({@code ™}, {@code ❤}, {@code ⚠}) is an
 *       emoji only when U+FE0F follows it; alone it stays text, which a
 *       font may draw. U+FE0E after any character asks for text, so it stays text.</li>
 *   <li>A sequence the set does not hold as a whole stays text as a whole: a skin-tone modifier,
 *       a keycap, tag characters or a ZWJ after the longest match mean the writer meant a
 *       sequence the set lacks (the set has no skin tones, keycaps or country flags), and drawing
 *       only its first part would show something else.</li>
 *   <li>An emoji newer than the running Java's Unicode data (a code point it reports as
 *       unassigned, as Java 17 does for Unicode 14 emoji) stays text: the outputs that keep text
 *       drop such a character, so every output treats it alike and the diagnostics report it as
 *       a removed character.</li>
 * </ul>
 */
final class UnicodeEmoji {

    /** The classpath location of the emoji set's shortcode index. */
    static final String INDEX = "emoji/emoji-index.properties";

    /** VARIATION SELECTOR-16: emoji presentation. */
    private static final int EMOJI_PRESENTATION = 0xFE0F;
    /** VARIATION SELECTOR-15: text presentation. */
    private static final int TEXT_PRESENTATION = 0xFE0E;
    /** ZERO WIDTH JOINER. */
    private static final int ZWJ = 0x200D;
    /** COMBINING ENCLOSING KEYCAP. */
    private static final int KEYCAP = 0x20E3;

    /**
     * Every code point with {@code Emoji=Yes} and {@code Emoji_Presentation=No} in the Unicode
     * emoji data, ascending: generated from {@code Character.isEmoji} and
     * {@code Character.isEmojiPresentation} on JDK 24. The library targets Java 17, which has
     * neither method, so the data is held here; {@code UnicodeEmojiTest} compares it with the
     * running JDK whenever the JDK has them.
     */
    static final int[] TEXT_DEFAULT = {
            0x0023, 0x002A, 0x0030, 0x0031, 0x0032, 0x0033, 0x0034, 0x0035, 0x0036,
            0x0037, 0x0038, 0x0039, 0x00A9, 0x00AE, 0x203C, 0x2049, 0x2122, 0x2139,
            0x2194, 0x2195, 0x2196, 0x2197, 0x2198, 0x2199, 0x21A9, 0x21AA, 0x2328,
            0x23CF, 0x23ED, 0x23EE, 0x23EF, 0x23F1, 0x23F2, 0x23F8, 0x23F9, 0x23FA,
            0x24C2, 0x25AA, 0x25AB, 0x25B6, 0x25C0, 0x25FB, 0x25FC, 0x2600, 0x2601,
            0x2602, 0x2603, 0x2604, 0x260E, 0x2611, 0x2618, 0x261D, 0x2620, 0x2622,
            0x2623, 0x2626, 0x262A, 0x262E, 0x262F, 0x2638, 0x2639, 0x263A, 0x2640,
            0x2642, 0x265F, 0x2660, 0x2663, 0x2665, 0x2666, 0x2668, 0x267B, 0x267E,
            0x2692, 0x2694, 0x2695, 0x2696, 0x2697, 0x2699, 0x269B, 0x269C, 0x26A0,
            0x26A7, 0x26B0, 0x26B1, 0x26C8, 0x26CF, 0x26D1, 0x26D3, 0x26E9, 0x26F0,
            0x26F1, 0x26F4, 0x26F7, 0x26F8, 0x26F9, 0x2702, 0x2708, 0x2709, 0x270C,
            0x270D, 0x270F, 0x2712, 0x2714, 0x2716, 0x271D, 0x2721, 0x2733, 0x2734,
            0x2744, 0x2747, 0x2763, 0x2764, 0x27A1, 0x2934, 0x2935, 0x2B05, 0x2B06,
            0x2B07, 0x3030, 0x303D, 0x3297, 0x3299, 0x1F170, 0x1F171, 0x1F17E, 0x1F17F,
            0x1F202, 0x1F237, 0x1F321, 0x1F324, 0x1F325, 0x1F326, 0x1F327, 0x1F328, 0x1F329,
            0x1F32A, 0x1F32B, 0x1F32C, 0x1F336, 0x1F37D, 0x1F396, 0x1F397, 0x1F399, 0x1F39A,
            0x1F39B, 0x1F39E, 0x1F39F, 0x1F3CB, 0x1F3CC, 0x1F3CD, 0x1F3CE, 0x1F3D4, 0x1F3D5,
            0x1F3D6, 0x1F3D7, 0x1F3D8, 0x1F3D9, 0x1F3DA, 0x1F3DB, 0x1F3DC, 0x1F3DD, 0x1F3DE,
            0x1F3DF, 0x1F3F3, 0x1F3F5, 0x1F3F7, 0x1F43F, 0x1F441, 0x1F4FD, 0x1F549, 0x1F54A,
            0x1F56F, 0x1F570, 0x1F573, 0x1F574, 0x1F575, 0x1F576, 0x1F577, 0x1F578, 0x1F579,
            0x1F587, 0x1F58A, 0x1F58B, 0x1F58C, 0x1F58D, 0x1F590, 0x1F5A5, 0x1F5A8, 0x1F5B1,
            0x1F5B2, 0x1F5BC, 0x1F5C2, 0x1F5C3, 0x1F5C4, 0x1F5D1, 0x1F5D2, 0x1F5D3, 0x1F5DC,
            0x1F5DD, 0x1F5DE, 0x1F5E1, 0x1F5E3, 0x1F5E8, 0x1F5EF, 0x1F5F3, 0x1F5FA, 0x1F6CB,
            0x1F6CD, 0x1F6CE, 0x1F6CF, 0x1F6E0, 0x1F6E1, 0x1F6E2, 0x1F6E3, 0x1F6E4, 0x1F6E5,
            0x1F6E9, 0x1F6F0, 0x1F6F3
    };

    /**
     * The index the engine itself draws from: {@code RichText.emoji} resolves shortcodes through
     * the class loader of the engine's core jar, so the index is read through the same one.
     */
    private static final UnicodeEmoji DEFAULT = new UnicodeEmoji(RichText.class.getClassLoader());

    /** A finder that matches nothing: every Unicode emoji stays text. */
    private static final UnicodeEmoji NONE = new UnicodeEmoji(Index.EMPTY);

    private final ClassLoader loader;
    private volatile Index index;

    /**
     * An emoji finder reading the index through {@code loader}.
     *
     * @param loader the class loader whose resources may hold the emoji set
     */
    UnicodeEmoji(ClassLoader loader) {
        this.loader = Objects.requireNonNull(loader, "loader");
    }

    private UnicodeEmoji(Index index) {
        this.loader = null;
        this.index = index;
    }

    /** @return the finder for the emoji set the engine draws from */
    static UnicodeEmoji getDefault() {
        return DEFAULT;
    }

    /** @return a finder that matches nothing, so every Unicode emoji stays text */
    static UnicodeEmoji none() {
        return NONE;
    }

    /**
     * A sequence found in a text: an emoji the set draws ({@code shortcode} set), or a sequence
     * that must stay text as a whole ({@code shortcode} is {@code null}).
     *
     * @param end       the index just past the sequence's last character in the text
     * @param shortcode the shortcode the set draws it under, or {@code null} to keep it as text
     * @param text      the sequence as written
     */
    record Match(int end, String shortcode, String text) {

        /** @return whether the set draws this sequence */
        boolean drawable() {
            return shortcode != null;
        }
    }

    /**
     * The emoji sequence that starts at {@code start} in {@code text}, if the set holds its
     * first character.
     *
     * @param text  the text
     * @param start a code point boundary in {@code text}
     * @return a drawable match (a trailing U+FE0F included); a match to keep as text when the
     * sequence is one the set does not draw as a whole; {@code null} when the set holds no
     * emoji starting there, or holds only the text-presentation character typed without U+FE0F
     */
    Match match(String text, int start) {
        Index idx = index();
        if (idx.byKey.isEmpty()) {
            return null;
        }
        int first = text.codePointAt(start);
        if (!idx.starts.contains(first)) {
            return null;
        }
        // The sequence's code points without U+FE0F (the index leaves it out), and the end in
        // the text after each one, a U+FE0F right after it included.
        int[] codePoints = new int[idx.maxLength];
        int[] ends = new int[idx.maxLength];
        int count = 0;
        int i = start;
        while (i < text.length() && count < idx.maxLength) {
            int cp = text.codePointAt(i);
            if (cp == EMOJI_PRESENTATION && count > 0) {
                i += Character.charCount(cp);
                ends[count - 1] = i;
                continue;
            }
            codePoints[count] = cp;
            i += Character.charCount(cp);
            ends[count++] = i;
        }
        for (int length = count; length > 0; length--) {
            String shortcode = idx.byKey.get(key(codePoints, length));
            if (shortcode == null) {
                continue;
            }
            int end = ends[length - 1];
            if (end < text.length() && text.codePointAt(end) == EMOJI_PRESENTATION) {
                end += Character.charCount(EMOJI_PRESENTATION);
            }
            int next = end < text.length() ? text.codePointAt(end) : -1;
            boolean selected = end > start + Character.charCount(first) && length == 1;
            if (next == TEXT_PRESENTATION || continuesSequence(next)) {
                int stop = sequenceEnd(text, end);
                return new Match(stop, null, text.substring(start, stop));
            }
            if (length == 1 && !selected && isTextDefault(first)) {
                return null; // text presentation by default: a font may draw it
            }
            String sequence = text.substring(start, end);
            if (hasUnassigned(sequence)) {
                // newer than the running Java's Unicode: the outputs that keep text (DOCX) drop it,
                // so it stays text in every output and is reported as a removed character alike
                return new Match(end, null, sequence);
            }
            return new Match(end, shortcode, sequence);
        }
        return null;
    }

    /**
     * The end of the sequence that goes on at {@code from}: presentation selectors, skin-tone
     * modifiers, keycaps, tag characters, and a ZWJ with the character it joins.
     */
    private static int sequenceEnd(String text, int from) {
        int i = from;
        while (i < text.length()) {
            int cp = text.codePointAt(i);
            if (cp == ZWJ) {
                i += Character.charCount(cp);
                if (i < text.length()) {
                    i += Character.charCount(text.codePointAt(i));
                }
            } else if (cp == EMOJI_PRESENTATION || cp == TEXT_PRESENTATION || continuesSequence(cp)) {
                i += Character.charCount(cp);
            } else {
                break;
            }
        }
        return i;
    }

    /** Whether a code point of {@code sequence} is unassigned in the running Java's Unicode data. */
    private static boolean hasUnassigned(String sequence) {
        return sequence.codePoints().anyMatch(cp -> Character.getType(cp) == Character.UNASSIGNED);
    }

    /** Whether a set index is on the classpath. */
    boolean isAvailable() {
        return !index().byKey.isEmpty();
    }

    /**
     * @param codePoint a code point
     * @return whether a sequence the set holds starts with it: {@link #match} finds nothing at a
     * code point for which this is {@code false}
     */
    boolean startsSequence(int codePoint) {
        Index idx = index();
        return codePoint >= idx.lowestStart && idx.starts.contains(codePoint);
    }

    /**
     * @return the lowest code point a sequence the set holds starts with, or
     * {@link Integer#MAX_VALUE} when the set holds none
     */
    int lowestStart() {
        return index().lowestStart;
    }

    static boolean isTextDefault(int codePoint) {
        return Arrays.binarySearch(TEXT_DEFAULT, codePoint) >= 0;
    }

    /** A code point that extends an emoji into a longer sequence. */
    private static boolean continuesSequence(int cp) {
        return cp == ZWJ || cp == KEYCAP
                || (cp >= 0x1F3FB && cp <= 0x1F3FF)   // skin-tone modifiers
                || (cp >= 0xE0020 && cp <= 0xE007F);  // tag characters (subdivision flags)
    }

    private static String key(int[] codePoints, int length) {
        StringBuilder key = new StringBuilder(length * 6);
        for (int n = 0; n < length; n++) {
            if (n > 0) {
                key.append('-');
            }
            key.append(Integer.toHexString(codePoints[n]));
        }
        return key.toString();
    }

    private Index index() {
        Index idx = index;
        if (idx == null) {
            synchronized (this) {
                idx = index;
                if (idx == null) {
                    idx = load();
                    index = idx;
                }
            }
        }
        return idx;
    }

    private Index load() {
        Properties props = new Properties();
        try (InputStream in = loader.getResourceAsStream(INDEX)) {
            if (in == null) {
                return Index.EMPTY;
            }
            props.load(in);
        } catch (IOException | IllegalArgumentException unreadable) {
            return Index.EMPTY; // an unreadable index draws nothing; the emoji stay text
        }
        Map<String, String> byKey = new HashMap<>();
        Set<Integer> starts = new HashSet<>();
        int maxLength = 1;
        for (String name : props.stringPropertyNames()) {
            String key = props.getProperty(name).trim().toLowerCase(Locale.ROOT);
            String shortcode = name.trim().toLowerCase(Locale.ROOT);
            if (key.isEmpty() || shortcode.isEmpty()) {
                continue;
            }
            String[] parts = key.split("-");
            int firstCodePoint;
            try {
                firstCodePoint = Integer.parseInt(parts[0], 16);
            } catch (NumberFormatException notHex) {
                continue;
            }
            // several shortcodes name one glyph (aliases); keep the same one on every run
            byKey.merge(key, shortcode, (a, b) -> a.compareTo(b) <= 0 ? a : b);
            starts.add(firstCodePoint);
            maxLength = Math.max(maxLength, parts.length);
        }
        return new Index(Map.copyOf(byKey), Set.copyOf(starts), maxLength);
    }

    /**
     * @param lowestStart the lowest of {@code starts}, or {@link Integer#MAX_VALUE} when it is
     *                    empty: the code points below it start nothing, so most characters of
     *                    Latin or Cyrillic text are ruled out without a set lookup
     */
    private record Index(Map<String, String> byKey, Set<Integer> starts, int maxLength, int lowestStart) {
        static final Index EMPTY = new Index(Map.of(), Set.of(), 1);

        Index(Map<String, String> byKey, Set<Integer> starts, int maxLength) {
            this(byKey, starts, maxLength, starts.stream().mapToInt(Integer::intValue).min().orElse(Integer.MAX_VALUE));
        }
    }
}
