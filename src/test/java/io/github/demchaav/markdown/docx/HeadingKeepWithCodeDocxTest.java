package io.github.demchaav.markdown.docx;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;
import io.github.demchaav.markdown.theme.tokens.PageTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.w3c.dom.Element;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * In the DOCX, a heading followed by a code block, a quote, an alert or a table is marked
 * keep-with-next ({@code w:keepNext}), so Word moves it to the next page together with that
 * block instead of leaving it alone at the bottom of a page.
 *
 * <p>Word paginates the DOCX itself: the PDF's page breaks do not travel with the file, only
 * these properties do. The engine writes them from the theme's
 * {@link PageTokens#keepHeadingWithNext()}. Each of these blocks is written as a table that
 * directly follows its heading. The last test pins that the property follows the token and is
 * not on every paragraph, so the checks above cannot pass on a document that is kept together
 * everywhere.</p>
 */
class HeadingKeepWithCodeDocxTest {

    /** A body paragraph before each heading: the last test checks that it is not marked. */
    private static final String FILLER = "Filler paragraph with enough words to take a full line of body text"
            + " on the page.\n\n";

    /** A block that follows a heading, and a text from its start. */
    enum Block {
        CODE("Heading before code", """
                ```java
                codeFirstLine = 1;
                codeSecondLine = 2;
                codeThirdLine = 3;
                ```
                """, "codeFirstLine"),
        QUOTE("Heading before a quote", """
                > quoteFirstWords of a quoted paragraph that runs to a second line in the body column,
                > so the quote is more than a line high.
                """, "quoteFirstWords"),
        ALERT("Heading before an alert", """
                > [!NOTE]
                > alertFirstWords of a note that the heading introduces.
                """, "alertFirstWords"),
        TABLE("Heading before a table", """
                | Key | Value |
                |---|---|
                | cellFirstKey | first value |
                | second key | second value |
                """, "cellFirstKey");

        final String heading;
        final String markdown;
        final String firstText;

        Block(String heading, String markdown, String firstText) {
            this.heading = heading;
            this.markdown = markdown;
            this.firstText = firstText;
        }
    }

    private static String document() {
        StringBuilder md = new StringBuilder("# Keep with next\n\n");
        for (Block block : Block.values()) {
            md.append(FILLER).append("## ").append(block.heading).append("\n\n").append(block.markdown).append('\n');
        }
        return md.append("Lead-in paragraph directly before a code block.\n\n")
                .append("```\nleadInCode = 1;\n```\n\n")
                .append(FILLER)
                .toString();
    }

    /** The default theme with the token set, as {@code HeadingKeepWithNextTest} builds it for the PDF. */
    private static MarkdownTheme theme(boolean keepHeadingWithNext) {
        MarkdownTheme base = DefaultMarkdownTheme.light();
        MarkdownTokens tokens = base.tokens();
        PageTokens page = tokens.page();
        return MarkdownTheme.builder(base)
                .tokens(tokens.withPage(new PageTokens(
                        page.pageSize(), page.margin(), page.contentWidth(), keepHeadingWithNext)))
                .build();
    }

    private static DocxBody render(boolean keepHeadingWithNext) {
        return DocxBody.read(MarkdownComposer.builder()
                .theme(theme(keepHeadingWithNext))
                .build()
                .render(document())
                .toDocxBytes());
    }

    @ParameterizedTest
    @EnumSource(Block.class)
    void headingIsKeptWithTheBlockItIntroduces(Block block) {
        DocxBody docx = render(true);
        Element heading = docx.paragraph(block.heading);

        assertThat(DocxBody.keepNext(heading)).as("the heading is marked keep-with-next").isTrue();

        Element next = docx.after(heading).get(0);
        assertThat(DocxBody.isTable(next)).as("the block after the heading is written as a table").isTrue();
        assertThat(DocxBody.text(next)).as("the block after the heading is its own block")
                .contains(block.firstText);
    }

    /**
     * The property comes from the theme and only from headings: without the token the heading
     * is not marked, and a body paragraph before a code block is not marked either way.
     */
    @Test
    void keepWithNextFollowsTheTokenAndStaysOffBodyParagraphs() {
        DocxBody kept = render(true);
        DocxBody untreated = render(false);

        for (Block block : Block.values()) {
            assertThat(DocxBody.keepNext(untreated.paragraph(block.heading)))
                    .as("without the token, %s is not kept with its block", block.heading)
                    .isFalse();
        }
        for (DocxBody docx : List.of(kept, untreated)) {
            assertThat(DocxBody.keepNext(docx.paragraphStarting("Lead-in paragraph")))
                    .as("a body paragraph before a code block is not kept with it")
                    .isFalse();
            assertThat(DocxBody.keepNext(docx.paragraphStarting("Filler paragraph")))
                    .as("a body paragraph before a heading is not kept with it")
                    .isFalse();
        }
    }
}
