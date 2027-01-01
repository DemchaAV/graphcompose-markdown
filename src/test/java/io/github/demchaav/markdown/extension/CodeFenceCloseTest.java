package io.github.demchaav.markdown.extension;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.CodeBlockNode;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static io.github.demchaav.markdown.extension.FrontMatterBesideBlocksTest.docxText;
import static io.github.demchaav.markdown.extension.FrontMatterBesideBlocksTest.pdfText;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A code fence that starts at the margin closes, for the {@code :::} scan as for Markdown, only on
 * a line indented by at most three columns; a deeper line is code, so the {@code :::} lines after
 * it stay in the code. A fence in a list item closes where Markdown closes it, or ends with the item.
 */
class CodeFenceCloseTest {

    private final FlexmarkMarkdownParser flexmark = new FlexmarkMarkdownParser();
    private final FlexmarkAstMapper mapper = new FlexmarkAstMapper();
    private final CustomBlockParser parser = new CustomBlockParser(flexmark, mapper);

    private static final MarkdownComposer COMPOSER = MarkdownComposer.create(DefaultMarkdownTheme.light());
    private static final MarkdownComposer UNSPLIT =
            MarkdownComposer.builder().theme(DefaultMarkdownTheme.light()).customBlocks(false).build();

    private List<MarkdownNode> markdown(String text) {
        return mapper.map(flexmark.parse(text)).blocks();
    }

    /** A fence closed by a deeper line runs on: the block lines after it are code, as Markdown reads them. */
    private static final List<String> DEEP_CLOSE = List.of(
            "```\ncode ZZCODE\n    ```\n::: note\nbody ZZB\n:::\n\nAfter ZZC\n",
            "~~~\ncode ZZCODE\n    ~~~\nnext ZZN\n::: note\nbody ZZB\n:::\n",
            "```\ncode ZZCODE\n\t```\n::: note\nbody ZZB\n:::\n",
            "```\ncode ZZCODE\n  \t```\n::: note\nbody ZZB\n:::\n",
            "```\ncode ZZCODE\n```\u2003\n::: note\nbody ZZB\n:::\n");

    @Test
    void aFenceClosedByADeeperLineKeepsTheBlockLinesInTheCode() {
        for (String markdown : DEEP_CLOSE) {
            List<MarkdownNode> blocks = parser.parse(markdown).blocks();
            assertThat(blocks).as(markdown).isEqualTo(markdown(markdown)).hasSize(1);
            assertThat(((CodeBlockNode) blocks.get(0)).code()).contains("::: note", "body ZZB");
        }
    }

    @Test
    void theCodeIsInThePdfAndTheDocxAsWithoutBlocks() throws Exception {
        for (String markdown : DEEP_CLOSE) {
            MarkdownComposer.Rendered split = COMPOSER.render(markdown);
            MarkdownComposer.Rendered whole = UNSPLIT.render(markdown);

            assertThat(pdfText(split.toPdfBytes())).as(markdown).isEqualTo(pdfText(whole.toPdfBytes()))
                    .contains("::: note", "body ZZB", ":::");
            assertThat(docxText(split.toDocxBytes())).as(markdown).isEqualTo(docxText(whole.toDocxBytes()))
                    .contains("::: note", "body ZZB");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"```", " ```", "   ```", "   ````  ", "```\t"})
    void aFenceIndentedByUpToThreeSpacesStillCloses(String close) {
        String markdown = "```\ncode\n" + close + "\n::: note\nbody\n:::\n";

        assertThat(parser.parse(markdown).blocks()).containsExactly(
                markdown("```\ncode\n```\n").get(0), new CustomBlockNode("note", null, markdown("body\n")));
    }

    /** In a list item Markdown counts the close's indent from the item's content. */
    @ParameterizedTest
    @ValueSource(strings = {"1. item\n   ```\n   code\n    ```\n", "1. item\n   ```\n   code\n      ```\n",
            "- item\n  ```\n  code\n    ```\n", "1. item\n   ```\n   code\n\t```\n", "- item\n  ```\n  code\n  \t```\n"})
    void aFenceInAListItemClosesWhereMarkdownClosesIt(String list) {
        List<MarkdownNode> blocks = parser.parse(list + "\n::: note\nbox\n:::\n").blocks();
        assertThat(blocks).containsExactly(markdown(list).get(0), new CustomBlockNode("note", null, markdown("box\n")));

        // a fence after it opens and closes at the margin, and the ::: lines in it stay code
        String after = list + "\n```\n::: note\nin code\n:::\n```\n";
        assertThat(parser.parse(after).blocks()).isEqualTo(markdown(after)).hasSize(2);
    }

    @Test
    void aListThatEndsEndsItsFenceAndTheBlockAfterItIsStillABlock() {
        // Markdown does not close the fence on the deep line, but the item ends at "plain"
        for (String markdown : List.of("- a\n\n  ```\n  code\n        ```\n\nplain\n\n:::warning\nbody\n:::\n",
                "- a\n\n  ```\n  code\n        ```\n:::warning\nbody\n:::\n")) {
            List<MarkdownNode> blocks = parser.parse(markdown).blocks();
            assertThat(blocks).as(markdown).last().isEqualTo(new CustomBlockNode("warning", null, markdown("body\n")));
        }
    }

    /** A line of backticks with a backtick after them is a code span in a paragraph, not a fence. */
    @Test
    void backticksWithABacktickAfterThemOpenNoFence() {
        for (String markdown : List.of(
                "```inline``` is how you write code.\n\n1. Step\n    ```\n    code\n    ```\n\n::: note\nHi\n:::\n",
                "``` a ``` b\n    ```\n\n::: tip\nT\n:::\n")) {
            List<MarkdownNode> blocks = parser.parse(markdown).blocks();
            assertThat(blocks).as(markdown).last().isInstanceOf(CustomBlockNode.class);
        }
        // the real fence opens on the line after, and its ::: lines are code, as Markdown reads them
        String markdown = "```js```\ntext\n\n```\n::: note\nin code\n:::\n```\n";
        assertThat(parser.parse(markdown).blocks()).isEqualTo(markdown(markdown));
        assertThat(parser.parse("~~~ a ` b\n::: note\nin code\n:::\n~~~\n").blocks())
                .isEqualTo(markdown("~~~ a ` b\n::: note\nin code\n:::\n~~~\n"));
    }

    @Test
    void insideABlockADeeperCloseLeavesTheBlockOpenToTheEnd() {
        // the close line is code, so the block runs to the end and nothing is lost (the
        // unclosed fence keeps the last line end the split lines give the block's content)
        String markdown = "::: note\n```\ncode ZZCODE\n    ```\n:::\n\nAfter ZZC\n";

        assertThat(parser.parse(markdown).blocks()).containsExactly(new CustomBlockNode("note", null,
                markdown("```\ncode ZZCODE\n    ```\n:::\n\nAfter ZZC\n\n")));
    }
}
