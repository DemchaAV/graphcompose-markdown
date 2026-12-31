package io.github.demchaav.markdown.tabs;

import io.github.demchaav.markdown.autolink.ReadBack;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.RemovedCharacter;
import io.github.demchaav.markdown.model.CodeBlockNode;
import io.github.demchaav.markdown.model.FrontMatterNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A tab inside text parts the words around it as one space does, in the PDF and in the DOCX, and
 * so is no longer a character the output removes. Tabs that are Markdown structure (a nested list,
 * an indented code block, the gap after a list marker) and tabs inside a code block keep their
 * meaning. A code span is one line of text, so a tab in it parts words too and reads as a space.
 */
class TabBetweenWordsTest {

    private static MarkdownComposer.Rendered render(String markdown) {
        return MarkdownComposer.create(DefaultMarkdownTheme.light()).render(markdown);
    }

    private static List<MarkdownDiagnostic> removedTabs(String markdown) {
        return render(markdown).diagnostics().stream()
                .filter(d -> d instanceof RemovedCharacter removed && removed.codePoint() == '\t')
                .toList();
    }

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            "a tab\there."                                 | a tab here.
            "a tab\t**bold** and\t[link](https://x.test)"  | a tab bold and link
            "ent&#9;here"                                  | ent here
            "# Head\tword"                                 | Head word
            "> quote\tword"                                | quote word
            "- item\tword"                                 | item word
            "[un\tdefined] ref"                            | [un defined] ref
            "![un\tdefined] ref"                           | ![un defined] ref
            "x[^no\tnote] y"                               | x[^no note] y
            """)
    void aTabBetweenWordsReadsAsASpaceInPdfAndDocx(String escaped, String expected) {
        String markdown = escaped.replace("\\t", "\t");
        ReadBack out = ReadBack.of(markdown);

        assertThat(out.pdfText()).isEqualTo(expected);
        assertThat(out.docxText()).isEqualTo(expected);
        assertThat(removedTabs(markdown)).isEmpty();
    }

    @Test
    void aTabInACodeSpanReadsAsASpace() {
        // The code chip's padding reads back as spaces of its own: compare with a typed space.
        ReadBack tab = ReadBack.of("`code\tspan` x");
        ReadBack space = ReadBack.of("`code span` x");

        assertThat(tab.pdfText()).isEqualTo(space.pdfText()).contains("code span");
        assertThat(tab.docxText()).isEqualTo(space.docxText()).contains("code span");
        assertThat(removedTabs("`code\tspan` x")).isEmpty();
    }

    @Test
    void aTabInATableCellReadsAsASpace() {
        String markdown = "| a | b |\n|---|---|\n| c\td | e |";
        ReadBack out = ReadBack.of(markdown);

        assertThat(out.pdfText()).contains("c d");
        assertThat(out.docxText()).contains("c d");
        assertThat(removedTabs(markdown)).isEmpty();
    }

    @Test
    void aTabInAFootnoteReadsAsASpace() {
        String markdown = "note[^1] x\n\n[^1]: in\tnote";
        ReadBack out = ReadBack.of(markdown);

        assertThat(out.pdfText()).endsWith("in note");
        assertThat(out.docxText()).endsWith("in note");
        assertThat(removedTabs(markdown)).isEmpty();
    }

    @Test
    void aHeadingWithATabAnchorsAsTheWordsItShows() {
        // The slug is made from the text the reader sees, so the tab is a hyphen like a space
        // (GitHub's slug drops the tab: "headword"); a link to #head-word lands on the heading.
        ReadBack out = ReadBack.of("# Head\tword\n\n[go](#head-word)");
        assertThat(out.docxBookmarks()).containsExactly("head_word");
        assertThat(out.docxAnchors()).containsExactly("head_word");
    }

    @Test
    void eachTabOfARunIsOneSpace() {
        // As wide as the same run of spaces typed in the source, which the output keeps too.
        assertThat(ReadBack.of("tabs\t\t\there").pdfText()).isEqualTo(ReadBack.of("tabs   here").pdfText())
                .isEqualTo("tabs   here");
        assertThat(ReadBack.of("tabs\t\t\there").docxText()).isEqualTo("tabs   here");
    }

    @Test
    void aTabInAFrontMatterValueReadsAsASpace() {
        String markdown = "---\ntitle: Front\tmatter\nauthor: An\tauthor\n---\n\ntext";
        MarkdownDocument doc = render(markdown).document();
        ReadBack out = ReadBack.of(markdown);

        FrontMatterNode front = (FrontMatterNode) doc.blocks().get(0);
        assertThat(front.first("title")).isEqualTo("Front matter");
        assertThat(out.pdfText()).startsWith("Front matter\nAn author");
        assertThat(removedTabs(markdown)).isEmpty();
    }

    @Test
    void tabsThatAreMarkdownStructureKeepTheirMeaning() {
        // A tab before a nested marker nests the list, a tab after a marker is the marker's gap,
        // and a leading tab opens an indented code block, whose tabs are expanded as before.
        assertThat(ReadBack.of("- a\n\t- nested\tb").pdfText()).isEqualTo("a\nnested b");
        assertThat(ReadBack.of("-\titem").pdfText()).isEqualTo("item");
        assertThat(render("\tindented\tcode").document().blocks())
                .containsExactly(new CodeBlockNode("", "indented\tcode"));
        assertThat(ReadBack.of("\tindented\tcode").pdfText()).isEqualTo("indented    code");
    }

    @Test
    void aCodeBlockKeepsItsTab() {
        assertThat(render("```\nblock\tcode\n```").document().blocks())
                .containsExactly(new CodeBlockNode("", "block\tcode"));
        assertThat(ReadBack.of("```\nblock\tcode\n```").pdfText()).isEqualTo("block    code");
        assertThat(removedTabs("```\nblock\tcode\n```")).isEmpty();
    }
}
