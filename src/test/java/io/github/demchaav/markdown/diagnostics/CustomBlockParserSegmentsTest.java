package io.github.demchaav.markdown.diagnostics;

import com.vladsch.flexmark.util.ast.Document;
import io.github.demchaav.markdown.extension.CustomBlockParser;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * {@link CustomBlockParser#parse(String, java.util.function.BiConsumer)} hands over each segment
 * the document is mapped from, in render order, with the 1-based source line its text starts on,
 * and maps the same document as {@link CustomBlockParser#parse(String)}.
 */
class CustomBlockParserSegmentsTest {

    private final CustomBlockParser parser =
            new CustomBlockParser(new FlexmarkMarkdownParser(), new FlexmarkAstMapper());

    /** A segment handed over: its text and its first line. */
    private record Segment(String text, int firstLine) {
    }

    private List<Segment> segments(String markdown) {
        List<Segment> found = new ArrayList<>();
        parser.parse(markdown, (tree, firstLine) -> found.add(new Segment(tree.getChars().toString(), firstLine)));
        return found;
    }

    @Test
    void eachSegmentComesInRenderOrderWithItsFirstLine() {
        String markdown = """
                # Title

                :::note
                Inside
                :::

                After
                """;

        assertThat(segments(markdown)).extracting(Segment::text, Segment::firstLine).containsExactly(
                tuple("# Title\n\n", 1),
                tuple("Inside\n", 4),
                tuple("\nAfter\n\n", 6));
    }

    @Test
    void aNestedBlockIsHandedOverWhereItStands() {
        String markdown = """
                Intro
                :::note
                Outer

                :::tip
                Deep
                :::
                Outer again
                :::
                End
                """;

        assertThat(segments(markdown)).extracting(Segment::text, Segment::firstLine).containsExactly(
                tuple("Intro\n", 1),
                tuple("Outer\n\n", 3),
                tuple("Deep\n", 6),
                tuple("Outer again\n", 8),
                tuple("End\n\n", 10));
    }

    @Test
    void aNodeLineIsTheFirstLinePlusItsLineInTheTree() {
        List<Integer> lines = new ArrayList<>();
        parser.parse(":::note\n\nfirst\n\nsecond\n:::\n", (tree, firstLine) -> {
            for (var node = tree.getFirstChild(); node != null; node = node.getNext()) {
                lines.add(firstLine + tree.getLineNumber(node.getStartOffset()));
            }
        });

        assertThat(lines).containsExactly(3, 5);
    }

    @Test
    void aDocumentWithoutBlocksIsOneSegmentFromLineOne() {
        assertThat(segments("Just text\n\nand more\n")).containsExactly(new Segment("Just text\n\nand more\n\n", 1));
    }

    @Test
    void anEmptyOrBlankDocumentHandsOverNothing() {
        assertThat(segments(null)).isEmpty();
        assertThat(segments("")).isEmpty();
        assertThat(segments("\n\n:::note\n\n:::\n")).isEmpty();
    }

    @Test
    void carriageReturnsAreLineEnds() {
        assertThat(segments("a\r\n:::note\r\nb\r:::\r\nc\r\n")).extracting(Segment::firstLine)
                .containsExactly(1, 3, 5);
    }

    @Test
    void aFenceInsideACodeBlockIsCode() {
        String markdown = """
                ```
                :::note
                ```

                :::tip
                x
                :::
                """;

        assertThat(segments(markdown)).extracting(Segment::firstLine).containsExactly(1, 6);
    }

    @Test
    void theDocumentIsTheOneParseStringMaps() {
        String markdown = "[^1] and :::\n\n:::note warn\n![a](b.png) [r]\n\n[r]: x\n:::\n\nEnd[^1]\n\n[^1]: Note.\n";

        MarkdownDocument withSegments = parser.parse(markdown, (tree, firstLine) -> { });

        assertThat(withSegments).isEqualTo(parser.parse(markdown));
    }

    @Test
    void aNullReceiverIsRefused() {
        assertThatThrownBy(() -> parser.parse("text", null))
                .isInstanceOf(NullPointerException.class)
                .hasMessage("segments");
    }

    @Test
    void eachTreeIsItsOwnDocument() {
        List<Document> trees = new ArrayList<>();
        parser.parse("a\n:::note\nb\n:::\nc\n", (tree, firstLine) -> trees.add(tree));

        assertThat(trees).hasSize(3).doesNotHaveDuplicates();
    }
}
