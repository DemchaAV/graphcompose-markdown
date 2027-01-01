package io.github.demchaav.markdown.footnotes;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.diagnostics.UnsupportedKind;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.OptionalInt;

import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.bookmarkParagraphs;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.documentXml;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.docxWayBackProblem;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.hyperlinkAnchors;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.linkProblem;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.paragraphs;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.wayBackProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * A cited footnote definition written anywhere a block can stand, in a quote, a list item,
 * another definition or a {@code :::} block, is shown once in the notes, in PDF and DOCX: its
 * citation's number links to it and it links back. A label defined twice shows its first
 * definition, as GitHub does, and every later one is reported, since no output shows it.
 */
class NestedFootnoteDefinitionTest {

    private static final MarkdownComposer COMPOSER = FootnoteWayBackTest.COMPOSER;
    private static final MarkdownComposer STRICT =
            MarkdownComposer.builder().theme(DefaultMarkdownTheme.light()).strictMode(true).build();

    /** A rendered document's two outputs and its diagnostics. */
    private record Out(FootnoteOutputs.Pdf pdf, String docx, List<UnsupportedContent> unsupported) {
        static Out of(String markdown) {
            MarkdownComposer.Rendered rendered = COMPOSER.render(markdown);
            return new Out(FootnoteOutputs.Pdf.read(rendered.toPdfBytes()), documentXml(rendered.toDocxBytes()),
                    rendered.diagnostics().stream()
                            .filter(d -> d instanceof UnsupportedContent)
                            .map(d -> (UnsupportedContent) d)
                            .toList());
        }
    }

    // ------------------------------------------------------------ every position

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            quote               | "Body [^q].\\n\\n> [^q]: QUOTEDEF\\n"                                        | Body   | QUOTEDEF
            quote between paras | "Body [^q].\\n\\n> before\\n>\\n> [^q]: QUOTEDEF\\n>\\n> after\\n"           | Body   | QUOTEDEF
            quote in a quote    | "Body [^n].\\n\\n> > [^n]: DEEPDEF\\n"                                       | Body   | DEEPDEF
            list item           | "Body [^l].\\n\\n- item\\n\\n  [^l]: LISTDEF\\n"                              | Body   | LISTDEF
            list item only      | "Body [^l].\\n\\n- [^l]: LISTONLYDEF\\n- second\\n"                           | Body   | LISTONLYDEF
            ordered list item   | "Body [^o].\\n\\n1. one\\n\\n   [^o]: ORDDEF\\n"                              | Body   | ORDDEF
            nested list item    | "- a\\n  - b [^k]\\n\\n    [^k]: NESTLISTDEF\\n"                             | b      | NESTLISTDEF
            quote citing itself | "> Quoted [^i].\\n>\\n> [^i]: INQUOTEDEF\\n"                                  | Quoted | INQUOTEDEF
            custom block        | "Body [^c].\\n\\n::: note\\nin block\\n\\n[^c]: CUSTOMDEF\\n:::\\n"           | Body   | CUSTOMDEF
            """)
    void aCitedDefinitionAnywhereIsShownOnceAndLinkedBothWays(String where, String escaped, String citing,
                                                             String note) {
        Out out = Out.of(unescape(escaped));

        assertThat(out.unsupported()).as("diagnostics").isEmpty();
        // PDF: the note is drawn once, the citation's [1] jumps to it, and the note's [1] jumps back
        assertThat(out.pdf().find(note)).hasSize(1);
        assertThat(forwardProblem(out.pdf(), 1, note)).isNull();
        assertThat(wayBackProblem(out.pdf(), 1, citing)).isNull();
        // DOCX: the note is one paragraph, bookmarked, and linked both ways
        assertThat(paragraphs(out.docx())).contains("[1]  " + note);
        assertThat(paragraphs(out.docx()).stream().filter(p -> p.contains(note))).hasSize(1);
        assertThat(bookmarkParagraphs(out.docx())).containsEntry("fn_1", "[1]  " + note);
        assertThat(hyperlinkAnchors(out.docx())).contains("fn_1");
        assertThat(docxWayBackProblem(out.docx(), 1, citing)).isNull();
        assertThat(linkProblem(out.docx())).isNull();
    }

    @Test
    void aDefinitionInsideAnotherIsShownAsItsOwnNote() {
        Out out = Out.of("Body [^a] and [^b].\n\n[^a]: ADEF\n\n    [^b]: NESTEDBDEF\n");

        assertThat(out.unsupported()).isEmpty();
        assertThat(out.pdf().find("ADEF")).hasSize(1);
        assertThat(out.pdf().find("NESTEDBDEF")).hasSize(1);
        assertThat(forwardProblem(out.pdf(), 1, "ADEF")).isNull();
        assertThat(forwardProblem(out.pdf(), 2, "NESTEDBDEF")).isNull();
        assertThat(wayBackProblem(out.pdf(), 2, "Body")).isNull();
        assertThat(paragraphs(out.docx())).containsSubsequence("[1]  ADEF", "[2]  NESTEDBDEF");
        assertThat(bookmarkParagraphs(out.docx())).containsEntry("fn_2", "[2]  NESTEDBDEF");
        assertThat(linkProblem(out.docx())).isNull();
    }

    @Test
    void theMapperOfOneTreeFindsDefinitionsAtEveryDepth() {
        // FlexmarkAstMapper.map and footnoteDefinitions, used without the ::: parser
        FlexmarkAstMapper mapper = new FlexmarkAstMapper();
        MarkdownDocument document = mapper.map(new FlexmarkMarkdownParser().parse(
                "Body [^q] [^l] [^b].\n\n> [^q]: Q\n\n- [^l]: L\n\n[^a]: A\n\n    [^b]: B\n"));

        assertThat(document.blocks().get(document.blocks().size() - 1)).isEqualTo(new FootnotesNode(List.of(
                note(1, "Q"), note(2, "L"), note(3, "B"))));
    }

    @Test
    void theMapperOfOneTreeKeepsTheFirstDefinitionOfALabel() {
        FlexmarkAstMapper mapper = new FlexmarkAstMapper();
        MarkdownDocument document = mapper.map(new FlexmarkMarkdownParser().parse(
                "Body [^d].\n\n> [^d]: FIRST\n\n[^d]: SECOND\n"));

        assertThat(document.blocks().get(document.blocks().size() - 1))
                .isEqualTo(new FootnotesNode(List.of(note(1, "FIRST"))));
    }

    @Test
    void aFlexmarkTreeRenderedAsItIsShowsNestedNotesAndReportsASecondDefinition() {
        // MarkdownComposer.render(Document): no ::: pass, the tree is mapped and scanned as it is
        MarkdownComposer.Rendered rendered = COMPOSER.render(new FlexmarkMarkdownParser().parse(
                "Body [^q].\n\n> [^q]: FIRST\n\n[^q]: SECOND\n"));

        assertThat(rendered.diagnostics()).containsExactly(uncited("[^q]: SECOND", 5));
        assertThat(paragraphs(documentXml(rendered.toDocxBytes()))).contains("[1]  FIRST")
                .noneMatch(p -> p.contains("SECOND"));
    }

    // ------------------------------------------------------------ ::: blocks

    @Test
    void aNoteInACustomBlockEndsWithTheBlock() {
        Out out = Out.of("Body [^c].\n\n::: note\nin block\n\n[^c]: CUSTOMDEF\n:::\n\nAfter.\n");

        assertThat(out.unsupported()).isEmpty();
        assertThat(paragraphs(out.docx())).contains("[1]  CUSTOMDEF");
        assertThat(paragraphs(out.docx())).noneMatch(p -> p.contains(":::"));
        assertThat(out.pdf().find(":::")).isEmpty();
    }

    @Test
    void aNoteRightBeforeACustomBlockEndsThere() {
        // the whole text reads the ::: lines as the note's lazy continuation; the body does not
        Out out = Out.of("Body [^x].\n\n[^x]: BEFOREFENCE\n::: note\ninside\n:::\n");

        assertThat(out.unsupported()).isEmpty();
        assertThat(paragraphs(out.docx())).contains("[1]  BEFOREFENCE", "inside");
        assertThat(out.pdf().find(":::")).isEmpty();
        assertThat(out.pdf().find("inside")).hasSize(1);
        assertThat(forwardProblem(out.pdf(), 1, "BEFOREFENCE")).isNull();
    }

    @Test
    void aNumberTheBodyDefinesNowhereStillHasItsNote() {
        // in the list item the whole text reads a definition (the ::: line at three spaces is the
        // item's lazy continuation); the ::: block's body, parsed on its own, reads the indented
        // line as code. The number comes from the whole text, so its note does too, and no
        // superscript is left without one.
        String markdown = "Body [^x].\n\n-   item\n   ::: note\n\n    [^x]: WHOLEONLY\n   :::\n";
        Out out = Out.of(markdown);

        assertThat(out.unsupported()).isEmpty();
        assertThat(out.pdf().find("WHOLEONLY")).hasSize(2); // as code in the block, and as the note
        assertThat(out.pdf().find("[1]")).hasSize(2);
        assertThat(forwardProblem(out.pdf(), 1, "WHOLEONLY")).isNull();
        // the note is the whole text's reading, which takes the closing ::: line as its lazy continuation
        assertThat(paragraphs(out.docx())).contains("[1]  WHOLEONLY :::");
        assertThat(linkProblem(out.docx())).isNull();
    }

    @Test
    void aDefinitionOnlyTheBodyReadsIsReportedAndItsCitationStaysText() {
        // the whole text reads the list item's fence as code, so nothing is numbered; the ::: block's
        // body reads a definition no output shows
        Out out = Out.of("Body [^x].\n\n- ```\n  ::: note\n  [^x]: INFENCE\n  :::\n  ```\n");

        assertThat(out.unsupported()).containsExactly(uncited("[^x]: INFENCE", 5));
        assertThat(out.pdf().find("[1]")).isEmpty();
        assertThat(out.pdf().find("[^x]")).hasSize(1);
        assertThat(paragraphs(out.docx())).noneMatch(p -> p.contains("INFENCE"));
    }

    // ------------------------------------------------------------ a label defined twice

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', quoteCharacter = '"', textBlock = """
            deeper first    | "Body [^d].\\n\\n> [^d]: DEEPFIRST\\n\\n[^d]: TOPSECOND\\n"  | DEEPFIRST | [^d]: TOPSECOND  | 5 | TOPSECOND
            top first       | "Body [^d].\\n\\n[^d]: TOPFIRST\\n\\n> [^d]: DEEPSECOND\\n"  | TOPFIRST  | [^d]: DEEPSECOND | 5 | DEEPSECOND
            both top level  | "Body [^a].\\n\\n[^a]: FIRST\\n\\n[^a]: SECOND\\n"            | FIRST     | [^a]: SECOND     | 5 | SECOND
            in the first    | "Body [^a].\\n\\n[^a]: OUTER\\n\\n    [^a]: INNER\\n"         | OUTER     | [^a]: INNER      | 5 | INNER
            """)
    void aLabelDefinedTwiceShowsItsFirstDefinitionAndReportsTheOther(String where, String escaped, String shown,
                                                                    String reported, int line, String lost) {
        Out out = Out.of(unescape(escaped));

        assertThat(out.unsupported()).containsExactly(uncited(reported, line));
        assertThat(out.unsupported().get(0).message())
                .isEqualTo("line " + line + ": footnote definition not used, not shown: \"" + reported + "\"");
        assertThat(paragraphs(out.docx())).contains("[1]  " + shown);
        assertThat(paragraphs(out.docx())).noneMatch(p -> p.contains(lost));
        assertThat(out.pdf().find(shown)).hasSize(1);
        assertThat(out.pdf().find(lost)).isEmpty();
        assertThat(forwardProblem(out.pdf(), 1, shown)).isNull();
    }

    @Test
    void aLabelDefinedTwiceInsideCustomBlocksReportsTheLaterWithItsLine() {
        Out out = Out.of("Body [^d].\n\n::: note\n[^d]: IN BLOCK\n:::\n\n[^d]: AFTER BLOCK\n");

        assertThat(out.unsupported()).containsExactly(uncited("[^d]: AFTER BLOCK", 7));
        assertThat(paragraphs(out.docx())).contains("[1]  IN BLOCK");
    }

    // ------------------------------------------------------------ reports

    @Test
    void anUncitedNestedDefinitionIsStillReportedAndACitedOneIsNot() {
        Out out = Out.of("Body [^c].\n\n> [^c]: CITED\n>\n> [^u]: UNCITED\n");

        assertThat(out.unsupported()).containsExactly(uncited("[^u]: UNCITED", 5));
        assertThat(paragraphs(out.docx())).contains("[1]  CITED");
    }

    @Test
    void strictModeAcceptsANestedCitedNoteAndRefusesASecondDefinition() {
        assertThat(STRICT.render("Body [^q].\n\n> [^q]: in a quote\n")).isNotNull();
        assertThatThrownBy(() -> STRICT.render("Body [^q].\n\n> [^q]: first\n\n[^q]: second\n"))
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> assertThat(e.diagnostics())
                        .containsExactly(uncited("[^q]: second", 5)));
    }

    // ------------------------------------------------------------ the container left behind

    @Test
    void theContainerADefinitionLeavesKeepsItsShape() {
        // a quote left empty stays an empty quote, a list item left empty keeps its bullet, as on GitHub
        FlexmarkAstMapper mapper = new FlexmarkAstMapper();
        MarkdownDocument quote = mapper.map(new FlexmarkMarkdownParser().parse("Body [^q].\n\n> [^q]: Q\n"));
        MarkdownDocument list = mapper.map(new FlexmarkMarkdownParser().parse("Body [^l].\n\n- [^l]: L\n- second\n"));

        assertThat(quote.blocks().get(1)).isEqualTo(new QuoteNode(List.of()));
        assertThat(((ListNode) list.blocks().get(1)).items().get(0)).isEqualTo(new ListItemNode(List.of(), null));
        // DOCX: the empty item is still a numbered (bulleted) paragraph
        String docx = documentXml(COMPOSER.render("Body [^l].\n\n- [^l]: L\n- second\n").toDocxBytes());
        assertThat(docx).containsPattern("<w:p><w:pPr><w:numPr>(?:(?!</w:p>).)*<w:t/></w:r></w:p>");
    }

    // ------------------------------------------------------------ helpers

    /**
     * What is wrong with the link of note {@code n}'s citation, or {@code null}: the first drawn
     * {@code [n]} (the citation) jumps to the page of the note's text (the last place it is drawn:
     * the notes come last), to a top at or at most 30 pt above its baseline.
     */
    private static String forwardProblem(FootnoteOutputs.Pdf pdf, int n, String note) {
        FootnoteOutputs.Link link = pdf.linkOver(pdf.first("[" + n + "]"));
        if (link == null) {
            return "citation [" + n + "] has no link";
        }
        List<FootnoteOutputs.Spot> drawn = pdf.find(note);
        if (drawn.isEmpty()) {
            return "'" + note + "' is not drawn";
        }
        FootnoteOutputs.Spot target = drawn.get(drawn.size() - 1);
        if (link.targetPage() != target.page() || link.targetTop() < target.y() || link.targetTop() > target.y() + 30) {
            return "citation [" + n + "] jumps to p" + link.targetPage() + " top " + link.targetTop()
                    + ", the note is on p" + target.page() + " at " + target.y();
        }
        return null;
    }

    private static FootnoteDefinitionNode note(int number, String text) {
        return new FootnoteDefinitionNode(number, List.of(new ParagraphNode(List.of(new TextRun(text)))));
    }

    private static UnsupportedContent uncited(String raw, int line) {
        return new UnsupportedContent(UnsupportedKind.UNCITED_FOOTNOTE, raw, OptionalInt.of(line));
    }

    private static String unescape(String escaped) {
        return escaped.replace("\\n", "\n");
    }
}
