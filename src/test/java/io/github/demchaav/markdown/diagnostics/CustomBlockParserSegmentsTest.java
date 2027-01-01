package io.github.demchaav.markdown.diagnostics;

import com.vladsch.flexmark.util.ast.Document;
import io.github.demchaav.markdown.extension.CustomBlockParser;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
    void wordsOnAnOpeningLineAreASegmentOnThatLineBeforeTheBlocksContent() {
        String markdown = """
                Intro
                ::: note warning Be careful
                Inside
                ::: tip Deeper words
                Deep
                :::
                :::
                ::: note warning
                One word
                :::
                """;

        assertThat(segments(markdown)).extracting(Segment::text, Segment::firstLine).containsExactly(
                tuple("Intro\n", 1),
                tuple("warning Be careful\n", 2),
                tuple("Inside\n", 3),
                tuple("Deeper words\n", 4),
                tuple("Deep\n", 5),
                tuple("One word\n", 9));
    }

    @Test
    void gluedTextIsASegmentOnTheOpeningLineAndWordsThatWouldStartABlockAreNone() {
        // "- first item" is shown as plain text, built from no tree
        String markdown = """
                Intro
                :::note[My *title*]
                Inside
                :::
                ::: note - first item
                :::
                """;

        assertThat(segments(markdown)).extracting(Segment::text, Segment::firstLine).containsExactly(
                tuple("Intro\n", 1),
                tuple("[My *title*]\n", 2),
                tuple("Inside\n", 3));
    }

    @Test
    void aFenceIndentedAsCodeBelongsToTheSegmentAroundIt() {
        assertThat(segments("Intro\n\n    ::: note\n    code\n    :::\n\nAfter\n"))
                .containsExactly(new Segment("Intro\n\n    ::: note\n    code\n    :::\n\nAfter\n", 1));
        assertThat(segments("::: note\nbody\n    :::\nstill inside\n"))
                .containsExactly(new Segment("body\n    :::\nstill inside\n\n", 2));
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
        assertThat(segments("Just text\n\nand more\n")).containsExactly(new Segment("Just text\n\nand more\n", 1));
    }

    /**
     * A text with no custom block is handed over as one tree of the whole text, its line ends
     * read as {@code \n}, from line 1: the composer takes that tree as the whole text's tree, so
     * the text is parsed once.
     */
    @ParameterizedTest
    @ValueSource(strings = {"Just text", "Just text\n", "Just text\n\n", "\n\nLeading blank lines\n",
            "a\r\nb\r\n", "a\rb\r", "```\nunclosed fence\n", "<!-- open comment\n",
            "x[^1]\n\n[^1]: note\n", "```\n:::note\n```\n"})
    void aDocumentWithoutBlocksIsHandedOverAsTheWholeTextFromLineOne(String markdown) {
        String normalized = markdown.replace("\r\n", "\n").replace('\r', '\n');

        assertThat(segments(markdown)).containsExactly(new Segment(normalized, 1));
    }

    @Test
    void aDocumentWithoutBlocksMapsAsTheWholeTextParsedAtOnce() {
        // the ::: pre-pass and customBlocks(false) map one parse of the same text
        FlexmarkMarkdownParser flexmark = new FlexmarkMarkdownParser();
        FlexmarkAstMapper mapper = new FlexmarkAstMapper();
        for (String markdown : List.of("```\ncode\n", "~~~java\nx\n  \n", "<div>\nhtml", "Text\n\n<!-- c\n",
                "text[^1]\n\n[^1]: note\n    ```\n    code\n")) {
            assertThat(parser.parse(markdown)).as(markdown).isEqualTo(mapper.map(flexmark.parse(markdown)));
        }
    }

    @Test
    void aDocumentWithBlocksIsStillParsedSegmentBySegment() {
        // the last segment keeps the line end the split lines give it
        assertThat(segments("Before\n:::note\nIn\n:::\nAfter\n")).containsExactly(
                new Segment("Before\n", 1), new Segment("In\n", 3), new Segment("After\n\n", 5));
    }

    @Test
    void aDashesLineBesideABlockReachesItsTreeAsAThematicBreakOnTheSameLines() {
        // the dashes are read as a thematic break: the same offsets, the same lines
        assertThat(segments("Intro\n:::note\n---\nx\n:::\n\n--- -\t\nafter\n")).containsExactly(
                new Segment("Intro\n", 1), new Segment("***\nx\n", 3), new Segment("\n*** *\t\nafter\n\n", 6));
        // only the first line that is not blank: a later --- is a heading underline, as written
        assertThat(segments(":::note\nx\n:::\n---\nTitle\n---\n")).containsExactly(
                new Segment("x\n", 2), new Segment("***\nTitle\n---\n\n", 4));
    }

    @Test
    void theSegmentAfterADashesLineWithWordsStartsOnTheLineAfterIt() {
        assertThat(segments("Intro\n:::note\nx\n:::\n\n--- words\nafter [l](https://x.y)\n")).containsExactly(
                new Segment("Intro\n", 1), new Segment("x\n", 3), new Segment("after [l](https://x.y)\n\n", 7));
        assertThat(segments(":::note\n--- one\n\n--- two\n---\nend\n:::\n")).containsExactly(
                new Segment("***\nend\n", 5));
        assertThat(segments(":::note\n--- words\n:::\n")).isEmpty();
    }

    @Test
    void aNodeAfterTheDashesKeepsItsSourceLine() {
        List<Integer> lines = new ArrayList<>();
        parser.parse("Intro\n:::note\nx\n:::\n--- words\n\nsecond\n\n---\n\nthird\n", (tree, firstLine) -> {
            if (firstLine > 3) {
                for (var node = tree.getFirstChild(); node != null; node = node.getNext()) {
                    lines.add(firstLine + tree.getLineNumber(node.getStartOffset()));
                }
            }
        });

        assertThat(lines).containsExactly(7, 9, 11);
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
