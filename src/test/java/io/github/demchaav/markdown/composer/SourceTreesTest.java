package io.github.demchaav.markdown.composer;

import com.vladsch.flexmark.util.ast.Document;
import io.github.demchaav.markdown.extension.CustomBlockParser;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link SourceTrees#line(com.vladsch.flexmark.util.ast.Node, int)} gives, for every position of
 * every tree, the line Flexmark's own {@link Document#getLineNumber(int)} gives, offset by the
 * tree's first source line: on the plain path (the text parsed as it is, raw line ends kept) and
 * on the {@code :::} path (the segments the custom-block pre-pass maps, and the whole text's
 * tree for the footnotes).
 */
class SourceTreesTest {

    private static final FlexmarkMarkdownParser PARSER = new FlexmarkMarkdownParser();
    private static final FlexmarkAstMapper MAPPER = new FlexmarkAstMapper();
    private static final CustomBlockParser CUSTOM = new CustomBlockParser(PARSER, MAPPER);

    static Stream<String> texts() {
        String benchmark = benchmark();
        return Stream.of(
                "",
                "\n",
                "\r",
                "\r\n",
                "one line, no line end",
                "one\ntwo\nthree",
                "one\ntwo\nthree\n",
                "one\r\ntwo\r\nthree",
                "one\rtwo\rthree\r",
                "mixed\r\nends\rhere\nand\r\n\r\nthere\n\r",
                "blank\n\n\n\nlines\n\n",
                "# Title\n\nText[^1] and <b>html</b> and $x$.\n\n[^1]: A note\n    on two lines\r\n\n[^2]: unused",
                ":::note\nInside $a$\r\n:::\nOutside <i>i</i>\n\n:::warning\r\n\r\n- item\r\n- item [^n]\r\n:::\n\n[^n]: note",
                ":::note\nnever closed\n\nstill inside",
                "```\n:::note\n```\n:::tip\nreal\n:::",
                benchmark,
                benchmark.replace("\n", "\r\n"),
                benchmark.replace("\n", "\r"));
    }

    @ParameterizedTest
    @MethodSource("texts")
    void thePlainPathGivesFlexmarksLineForEveryPosition(String text) {
        Document tree = PARSER.parse(text);
        SourceTrees source = SourceTrees.of(tree);
        assertSameLines(source, tree, 1);
        assertThat(source.whole()).isSameAs(tree);
    }

    @ParameterizedTest
    @MethodSource("texts")
    void theCustomBlockPathGivesFlexmarksLineForEveryPositionOfEveryTree(String text) {
        List<Document> segments = new ArrayList<>();
        Map<Document, Integer> firstLines = new IdentityHashMap<>();
        CUSTOM.parse(text, (tree, firstLine) -> {
            segments.add(tree);
            firstLines.put(tree, firstLine);
        });
        String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
        SourceTrees source = SourceTrees.of(segments, firstLines, normalized, PARSER::parse);
        for (Document segment : segments) {
            assertSameLines(source, segment, firstLines.get(segment));
        }
        if (normalized.contains("[^")) {
            assertSameLines(source, source.whole(), 1);
        }
    }

    @Test
    void aTextWithNoFootnoteDefinitionIsNotParsedWhole() {
        List<String> parsed = new ArrayList<>();
        SourceTrees source = SourceTrees.of(List.of(PARSER.parse("Text [link](x) and ^caret.\n")), Map.of(),
                "Text [link](x) and ^caret.\n", text -> {
                    parsed.add(text);
                    return PARSER.parse(text);
                });
        assertThat(source.footnotes(MAPPER)).isEmpty();
        assertThat(parsed).isEmpty();
        assertThatThrownBy(source::whole).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aTextWithAFootnoteDefinitionIsParsedWholeOnceAndGivesTheUsedDefinitionsByNumber() {
        String text = "B[^b] then A[^a].\n\n[^a]: first\n\n[^unused]: never\n\n[^b]: second\n";
        List<String> parsed = new ArrayList<>();
        SourceTrees source = SourceTrees.of(List.of(PARSER.parse(text)), Map.of(), text, whole -> {
            parsed.add(whole);
            return PARSER.parse(whole);
        });
        List<String> labels = source.footnotes(MAPPER).stream().map(block -> block.getText().toString()).toList();
        assertThat(labels).containsExactly("b", "a");
        assertThat(source.footnotes(MAPPER)).isSameAs(source.footnotes(MAPPER));
        assertThat(parsed).containsExactly(text);
    }

    @Test
    void aTextWithNoCustomBlockIsParsedOnce() {
        // the pre-pass hands over its parse of the whole text, which serves the footnotes too
        String text = "Body[^n] <b>x</b>\r\n\r\n[^n]: Note <i>y</i>\r\n";
        List<Document> segments = new ArrayList<>();
        Map<Document, Integer> firstLines = new IdentityHashMap<>();
        CUSTOM.parse(text, (tree, firstLine) -> {
            segments.add(tree);
            firstLines.put(tree, firstLine);
        });
        List<String> parsed = new ArrayList<>();
        SourceTrees source = SourceTrees.of(segments, firstLines, text.replace("\r\n", "\n"), whole -> {
            parsed.add(whole);
            return PARSER.parse(whole);
        });

        assertThat(source.footnotes(MAPPER)).hasSize(1);
        assertThat(source.whole()).isSameAs(segments.get(0));
        assertThat(parsed).isEmpty();
    }

    @Test
    void aSegmentThatIsNotTheWholeTextIsNotTakenForIt() {
        // one segment from line 1, but the text goes on with a custom block of blank content
        String text = "Body[^n]\n\n[^n]: Note\n:::note\n\n:::\n";
        List<Document> segments = new ArrayList<>();
        Map<Document, Integer> firstLines = new IdentityHashMap<>();
        CUSTOM.parse(text, (tree, firstLine) -> {
            segments.add(tree);
            firstLines.put(tree, firstLine);
        });
        List<String> parsed = new ArrayList<>();
        SourceTrees source = SourceTrees.of(segments, firstLines, text, whole -> {
            parsed.add(whole);
            return PARSER.parse(whole);
        });

        assertThat(segments).hasSize(1);
        assertThat(firstLines.get(segments.get(0))).isEqualTo(1);
        assertThat(source.whole()).isNotSameAs(segments.get(0));
        assertThat(parsed).containsExactly(text);
    }

    @Test
    void theDiagnosticsOfATextWithoutFootnotesKeepTheirLines() {
        String text = ":::note\nInside <b>bold</b> and $x$\n:::\n\nAfter <i>it</i> and $$y$$\r\n";
        List<String> lines = MarkdownComposer.create(io.github.demchaav.markdown.theme.DefaultMarkdownTheme.light())
                .render(text).diagnostics().stream().map(Object::toString).toList();
        assertThat(lines).containsExactly(
                "UnsupportedContent[kind=HTML_INLINE, raw=<b>, line=OptionalInt[2]]",
                "UnsupportedContent[kind=HTML_INLINE, raw=</b>, line=OptionalInt[2]]",
                "UnsupportedContent[kind=FORMULA, raw=$x$, line=OptionalInt[2]]",
                "UnsupportedContent[kind=HTML_INLINE, raw=<i>, line=OptionalInt[5]]",
                "UnsupportedContent[kind=HTML_INLINE, raw=</i>, line=OptionalInt[5]]",
                "UnsupportedContent[kind=FORMULA, raw=$$y$$, line=OptionalInt[5]]");
    }

    /** Every position of the tree, one past its end and a little beyond included. */
    private static void assertSameLines(SourceTrees source, Document tree, int firstLine) {
        int length = tree.getChars().length();
        for (int offset = 0; offset <= length + 2; offset++) {
            assertThat(source.line(tree, offset))
                    .as("position %d of %d in %s", offset, length, abbreviate(tree.getChars().toString()))
                    .isEqualTo(firstLine + tree.getLineNumber(offset));
        }
    }

    private static String abbreviate(String text) {
        String shown = text.replace("\r", "\\r").replace("\n", "\\n");
        return shown.length() <= 60 ? "\"" + shown + "\"" : "\"" + shown.substring(0, 60) + "...\"";
    }

    private static String benchmark() {
        try (InputStream in = SourceTreesTest.class.getResourceAsStream(
                "/markdown/benchmark/rendering-benchmark.md")) {
            assertThat(in).as("the benchmark resource").isNotNull();
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
