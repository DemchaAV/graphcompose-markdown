package io.github.demchaav.markdown.extension;

import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.CodeBlockNode;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.FootnoteRefRun;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CustomBlockParserTest {

    private final CustomBlockParser parser =
            new CustomBlockParser(new FlexmarkMarkdownParser(), new FlexmarkAstMapper());

    @Test
    void extractsCalloutWithTypeAndVariantAroundNormalText() {
        MarkdownDocument doc = parser.parse("""
                # Title

                :::callout warning
                Be careful here.
                :::

                After.
                """);

        assertThat(doc.blocks()).hasSize(3);
        assertThat(doc.blocks().get(0)).isInstanceOf(HeadingNode.class);

        CustomBlockNode callout = (CustomBlockNode) doc.blocks().get(1);
        assertThat(callout.type()).isEqualTo("callout");
        assertThat(callout.variant()).isEqualTo("warning");
        assertThat(callout.content().get(0)).isInstanceOf(ParagraphNode.class);

        assertThat(doc.blocks().get(2)).isInstanceOf(ParagraphNode.class);
    }

    @Test
    void supportsNestedCustomBlocks() {
        MarkdownDocument doc = parser.parse("""
                :::callout
                outer text

                :::note info
                inner text
                :::
                :::
                """);

        CustomBlockNode outer = (CustomBlockNode) doc.blocks().get(0);
        assertThat(outer.type()).isEqualTo("callout");
        assertThat(outer.variant()).isNull();
        assertThat(outer.content()).anySatisfy(n -> assertThat(n).isInstanceOf(CustomBlockNode.class));

        CustomBlockNode inner = (CustomBlockNode) outer.content().stream()
                .filter(CustomBlockNode.class::isInstance).findFirst().orElseThrow();
        assertThat(inner.type()).isEqualTo("note");
        assertThat(inner.variant()).isEqualTo("info");
    }

    @Test
    void resolvesFootnotesAcrossCustomBlockSegments() {
        MarkdownDocument doc = parser.parse("""
                Intro with a note.[^a]

                :::callout info
                Inside a custom block.
                :::

                [^a]: Defined after the block.
                """);

        // The reference (first segment) resolves even though the definition (last segment)
        // is parsed separately from it.
        ParagraphNode intro = (ParagraphNode) doc.blocks().get(0);
        assertThat(intro.content()).anySatisfy(n -> assertThat(n).isInstanceOf(FootnoteRefRun.class));

        // Exactly one footnotes block, at the end, with the definition numbered 1.
        assertThat(doc.blocks()).filteredOn(n -> n instanceof FootnotesNode).hasSize(1);
        FootnotesNode notes = (FootnotesNode) doc.blocks().get(doc.blocks().size() - 1);
        assertThat(notes.definitions()).hasSize(1);
        assertThat(notes.definitions().get(0).number()).isEqualTo(1);
    }

    @Test
    void passesThroughPlainMarkdownUnchanged() {
        MarkdownDocument doc = parser.parse("Just a paragraph.\n\nAnd another.");

        assertThat(doc.blocks()).hasSize(2);
        assertThat(doc.blocks()).allSatisfy(n -> assertThat(n).isInstanceOf(ParagraphNode.class));
    }

    // ------------------------------------------------ a ::: line indented as code is Markdown's

    private final FlexmarkMarkdownParser flexmark = new FlexmarkMarkdownParser();
    private final FlexmarkAstMapper mapper = new FlexmarkAstMapper();

    /** The document plain Markdown makes of the text, with no {@code :::} block at all. */
    private List<MarkdownNode> markdown(String text) {
        return mapper.map(flexmark.parse(text)).blocks();
    }

    @ParameterizedTest
    @ValueSource(strings = {"    ", "\t", "  \t", " \t", "   \t"})
    void aFenceIndentedByFourColumnsAfterABlankLineIsCodeWithAllItsLines(String indent) {
        String text = "Intro.\n\n" + indent + "::: note\n" + indent + "inside\n" + indent + ":::\n\nAfter.\n";

        MarkdownDocument doc = parser.parse(text);

        assertThat(doc.blocks()).containsExactly(
                markdown("Intro.\n").get(0), new CodeBlockNode("", "::: note\ninside\n:::"),
                markdown("After.\n").get(0));
        assertThat(doc.blocks()).isEqualTo(markdown(text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "  ", "   "})
    void aFenceIndentedByUpToThreeSpacesOpensABlock(String indent) {
        MarkdownDocument doc = parser.parse(indent + "::: note\n" + indent + "body\n" + indent + ":::\n\nAfter.\n");

        assertThat(doc.blocks()).containsExactly(
                new CustomBlockNode("note", null, markdown("body\n")), markdown("After.\n").get(0));
    }

    @Test
    void aFenceIndentedByFourSpacesInAListItemStaysInTheItemAsText() {
        String text = "- item\n\n    ::: note\n    listed\n    :::\n\nAfter.\n";

        assertThat(parser.parse(text).blocks()).isEqualTo(markdown(text))
                .noneMatch(CustomBlockNode.class::isInstance);
    }

    @Test
    void aFenceIndentedByTwoSpacesInAListItemStillOpensABlockAfterTheList() {
        MarkdownDocument doc = parser.parse("- item\n\n  ::: note\n  listed\n  :::\n\nAfter.\n");

        assertThat(doc.blocks()).containsExactly(markdown("- item\n").get(0),
                new CustomBlockNode("note", null, markdown("listed\n")), markdown("After.\n").get(0));
    }

    @Test
    void aClosingFenceIndentedByFourSpacesDoesNotCloseTheBlock() {
        // the block runs to the end of the text, and the indented line is text inside it
        MarkdownDocument doc = parser.parse("::: note\nbody\n    :::\n\nAfter.\n");

        assertThat(doc.blocks()).containsExactly(
                new CustomBlockNode("note", null, markdown("body\n    :::\n\nAfter.\n")));
        assertThat(markdown("body\n    :::\n").get(0)).isEqualTo(markdown("body\n:::\n").get(0));
    }

    @Test
    void aFenceIndentedAsCodeInsideABlockIsCodeThere() {
        MarkdownDocument doc = parser.parse("::: note\n\n    ::: tip\n    code\n    :::\n\n:::\n\nAfter.\n");

        assertThat(doc.blocks()).containsExactly(
                new CustomBlockNode("note", null, List.of(new CodeBlockNode("", "::: tip\ncode\n:::"))),
                markdown("After.\n").get(0));
    }

    @Test
    void aFenceWithoutASpaceOrRightAfterAParagraphStillOpensABlock() {
        assertThat(parser.parse(":::note\nbody\n:::\n").blocks())
                .containsExactly(new CustomBlockNode("note", null, markdown("body\n")));
        assertThat(parser.parse("Para\n::: note\nbody\n:::\n").blocks()).containsExactly(
                markdown("Para\n").get(0), new CustomBlockNode("note", null, markdown("body\n")));
    }

    // ------------------------------------------------------------- words on the opening line

    @Test
    void wordsAfterAKnownVariantAreTheFirstParagraphWithTheVariant() {
        MarkdownDocument doc = parser.parse("::: note warning Be *careful* here\nbody\n:::\n");

        assertThat(doc.blocks()).containsExactly(new CustomBlockNode("note", "warning",
                List.of(markdown("warning Be *careful* here\n").get(0), markdown("body\n").get(0))));
    }

    @Test
    void wordsWithoutAVariantKeepTheirFirstWord() {
        // "Be" is still read as the variant, as before, and shown with the rest
        MarkdownDocument doc = parser.parse("::: note Be careful here\nbody\n:::\n");

        assertThat(doc.blocks()).containsExactly(new CustomBlockNode("note", "Be",
                List.of(markdown("Be careful here\n").get(0), markdown("body\n").get(0))));
    }

    @Test
    void oneWordAfterTheTypeIsTheVariantAndIsNotShown() {
        assertThat(parser.parse("::: callout warning  \nbody\n:::\n").blocks())
                .containsExactly(new CustomBlockNode("callout", "warning", markdown("body\n")));
        assertThat(parser.parse("::: callout\nbody\n:::\n").blocks())
                .containsExactly(new CustomBlockNode("callout", null, markdown("body\n")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"::: note\twarning Be careful", "::: note   warning  Be careful  ", "::: note warning Be careful\t"})
    void tabsAndRunsOfSpacesAroundTheWordsAreWhiteSpace(String opening) {
        assertThat(parser.parse(opening + "\nbody\n:::\n").blocks()).containsExactly(new CustomBlockNode("note",
                "warning", List.of(markdown(opening.substring(8).strip() + "\n").get(0), markdown("body\n").get(0))));
    }

    @Test
    void wordsThatReadAsOtherMarkdownShowAsMarkdownMakesThem() {
        MarkdownDocument doc = parser.parse("::: note - first item\nbody\n:::\n");

        assertThat(doc.blocks()).containsExactly(new CustomBlockNode("note", "-",
                List.of(markdown("- first item\n").get(0), markdown("body\n").get(0))));
    }

    @ParameterizedTest
    @ValueSource(strings = {":::note[My title]", ":::note{.cls}", ":::note:", ":::noteé", ":::note{.cls} two words"})
    void textGluedToTheTypeIsLeftOutAsBefore(String opening) {
        assertThat(parser.parse(opening + "\nbody\n:::\n").blocks())
                .containsExactly(new CustomBlockNode("note", null, markdown("body\n")));
    }

    @Test
    void wordsOnTheOpeningLineOfABlockWithoutABodyAreItsOnlyParagraph() {
        assertThat(parser.parse("::: note warning Be careful\n:::\n").blocks()).containsExactly(
                new CustomBlockNode("note", "warning", markdown("warning Be careful\n")));
    }

    @Test
    void wordsOnTheOpeningLineOfANestedBlockAreItsFirstParagraph() {
        MarkdownDocument doc = parser.parse("::: note\nouter\n\n::: tip info Deep words\ninner\n:::\n:::\n");

        assertThat(doc.blocks()).containsExactly(new CustomBlockNode("note", null, List.of(
                markdown("outer\n").get(0),
                new CustomBlockNode("tip", "info", List.of(
                        markdown("info Deep words\n").get(0), markdown("inner\n").get(0))))));
    }

    @Test
    void aFootnoteReferenceInTheWordsIsNumberedAndItsNoteShown() {
        MarkdownDocument doc = parser.parse("::: note warning See this[^a] please\nbody\n:::\n\n[^a]: The note.\n");

        CustomBlockNode block = (CustomBlockNode) doc.blocks().get(0);
        ParagraphNode words = (ParagraphNode) block.content().get(0);
        assertThat(words.content()).anySatisfy(n -> assertThat(n).isEqualTo(new FootnoteRefRun(1)));
        FootnotesNode notes = (FootnotesNode) doc.blocks().get(doc.blocks().size() - 1);
        assertThat(notes.definitions()).containsExactly(
                new FootnoteDefinitionNode(1, List.of(markdown("The note.\n").get(0))));
    }
}
