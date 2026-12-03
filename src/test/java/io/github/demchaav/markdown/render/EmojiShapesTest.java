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
}
