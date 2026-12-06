package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.node.InlineRun;
import com.demcha.compose.document.node.InlineShapeRun;
import com.demcha.compose.document.node.InlineTextRun;
import com.demcha.compose.document.style.DocumentTextStyle;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Geometric emoji become inline vector shapes (so they survive in PDF instead of a
 * missing-glyph "?"); everything else is left as text.
 */
class EmojiShapesTest {

    private static final DocumentTextStyle STYLE = DocumentTextStyle.DEFAULT;
    /** Geometric shapes only: the emoji set is on the test classpath and is tested apart. */
    private static final UnicodeEmoji NONE = UnicodeEmoji.none();

    @Test
    void detectsMappableEmojiOnly() {
        assertThat(EmojiShapes.contains("a 🔴 b", NONE)).isTrue();   // red circle
        assertThat(EmojiShapes.contains("🟩 done", NONE)).isTrue();   // green square
        assertThat(EmojiShapes.contains("⭐ top", NONE)).isTrue();    // star
        assertThat(EmojiShapes.contains("plain text", NONE)).isFalse();
        assertThat(EmojiShapes.contains("smiley 😀 rocket 🚀", NONE)).isFalse(); // non-geometric: untouched without the set
    }

    @Test
    void replacesEmojiWithShapeRunsAroundText() {
        RichText rich = RichText.empty();
        EmojiShapes.append(rich, "🔴 blocker", STYLE, 12.0, NONE);

        List<InlineRun> runs = rich.runs();
        assertThat(runs).hasSize(2);
        assertThat(runs.get(0)).isInstanceOf(InlineShapeRun.class);            // the dot
        assertThat(runs.get(1)).isInstanceOf(InlineTextRun.class);             // " blocker"
        assertThat(((InlineTextRun) runs.get(1)).text()).isEqualTo(" blocker");
    }

    @Test
    void interleavesMultipleEmoji() {
        RichText rich = RichText.empty();
        EmojiShapes.append(rich, "🔴 a 🟢 b", STYLE, 12.0, NONE);
        // shape, " a ", shape, " b"
        List<InlineRun> runs = rich.runs();
        assertThat(runs).hasSize(4);
        assertThat(runs.get(0)).isInstanceOf(InlineShapeRun.class);
        assertThat(runs.get(2)).isInstanceOf(InlineShapeRun.class);
    }

    @Test
    void plainTextStaysASingleTextRun() {
        RichText rich = RichText.empty();
        EmojiShapes.append(rich, "no emoji here", STYLE, 12.0, NONE);
        assertThat(rich.runs()).hasSize(1);
        assertThat(rich.runs().get(0)).isInstanceOf(InlineTextRun.class);
    }

    /**
     * The check before the scan rules out no text the scan would draw an emoji in: for every
     * code point, alone, with U+FE0F after it and between letters, with the emoji set and
     * without it, {@code contains} answers as the scan of every code point does.
     */
    @Test
    void theCheckBeforeTheScanChangesNoAnswerForAnyCodePoint() {
        for (UnicodeEmoji emoji : List.of(UnicodeEmoji.getDefault(), NONE)) {
            int drawn = 0;
            for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
                if (Character.isSurrogate((char) cp) && cp <= 0xFFFF) {
                    continue;
                }
                String alone = Character.toString(cp);
                for (String text : List.of(alone, alone + "\uFE0F", "a" + alone + "\uFE0Fb")) {
                    boolean scanned = EmojiShapes.scan(text, emoji);
                    if (EmojiShapes.contains(text, emoji) != scanned) {
                        throw new AssertionError(String.format("U+%04X in \"%s\": contains says %s, the scan %s",
                                cp, text, !scanned, scanned));
                    }
                    drawn += scanned ? 1 : 0;
                }
            }
            assertThat(drawn).as("emoji drawn with %s", emoji == NONE ? "no set" : "the set").isPositive();
        }
    }

    /** Every code point a sequence of the emoji set starts with passes the check. */
    @Test
    void everyFirstCodePointOfTheSetPassesTheCheck() throws java.io.IOException {
        java.util.Properties index = new java.util.Properties();
        try (java.io.InputStream in = RichText.class.getClassLoader().getResourceAsStream(UnicodeEmoji.INDEX)) {
            assertThat(in).as("the emoji set's index on the test classpath").isNotNull();
            index.load(in);
        }
        UnicodeEmoji emoji = UnicodeEmoji.getDefault();
        int firsts = 0;
        for (String name : index.stringPropertyNames()) {
            int first = Integer.parseInt(index.getProperty(name).trim().split("-")[0], 16);
            assertThat(emoji.startsSequence(first)).as("U+%04X (%s)", first, name).isTrue();
            assertThat(EmojiShapes.mayContain("x" + Character.toString(first) + "y", emoji))
                    .as("U+%04X (%s)", first, name).isTrue();
            firsts++;
        }
        assertThat(firsts).isGreaterThan(1000);
        assertThat(emoji.lowestStart()).isLessThanOrEqualTo(0x203C);
        // Latin and Cyrillic text, digits and keycap-like punctuation hold no start code point
        assertThat(EmojiShapes.mayContain("Plain text, digits 0123 and #-*: «Привет» — done", emoji)).isFalse();
    }
}
