package io.github.demchaav.markdown.footnotes;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;
import io.github.demchaav.markdown.theme.tokens.PageTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.docxWayBackProblem;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.documentXml;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.linkProblem;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.wayBackProblem;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every footnote a block is the first to cite links back to that block, in PDF and DOCX: each
 * note of a paragraph, a heading, a list item (tight or loose), a table cell, a quote and a note's
 * own text, not only the first. The way back lands at the top of the block. The anchors that make
 * it change nothing else: a block citing several fresh notes lays out and paginates exactly like
 * the same block citing notes that already have their anchors, and a DOCX holds no bookmark name
 * twice and no link to a bookmark that does not exist.
 */
class FootnoteWayBackTest {

    static final MarkdownComposer COMPOSER = MarkdownComposer.create(DefaultMarkdownTheme.light());

    /** A rendered document, read back in both formats. */
    record Out(FootnoteOutputs.Pdf pdf, String docx) {
        static Out of(String markdown) {
            return of(markdown, COMPOSER);
        }

        static Out of(String markdown, MarkdownComposer composer) {
            MarkdownComposer.Rendered rendered = composer.render(markdown);
            return new Out(FootnoteOutputs.Pdf.read(rendered.toPdfBytes()), documentXml(rendered.toDocxBytes()));
        }

        /** Asserts each note's way back lands on the block that starts with {@code blockStart}. */
        void wayBack(String blockStart, int... notes) {
            for (int n : notes) {
                assertThat(wayBackProblem(pdf, n, blockStart)).as("PDF note [%d]", n).isNull();
                assertThat(docxWayBackProblem(docx, n, blockStart)).as("DOCX note [%d]", n).isNull();
            }
            assertThat(linkProblem(docx)).as("DOCX links").isNull();
        }
    }

    static String filler(int paragraphs) {
        StringBuilder b = new StringBuilder("Intro.\n\n");
        for (int i = 0; i < paragraphs; i++) {
            b.append("Filler paragraph ").append(i).append(".\n\n");
        }
        return b.toString();
    }

    @Test
    void everyNoteOfAParagraphLinksBackToIt() {
        Out out = Out.of("Intro.\n\nA paragraph cites one[^a] and two[^b] notes.\n\nAfter.\n\n[^a]: Note A.\n[^b]: Note B.\n");
        out.wayBack("A paragraph cites", 1, 2);
    }

    @Test
    void everyNoteOfAHeadingLinksBackToIt() {
        Out out = Out.of("Intro.\n\n## A heading cites[^a] two[^b]\n\nBody.\n\n[^a]: Note A.\n[^b]: Note B.\n");
        out.wayBack("A heading cites", 1, 2);
    }

    @Test
    void everyNoteOfAHeadingLinksBackToItWhenHeadingsAreNotKeptWithTheNextBlock() {
        MarkdownTheme base = DefaultMarkdownTheme.light();
        MarkdownTokens tokens = base.tokens();
        PageTokens page = tokens.page();
        MarkdownComposer loose = MarkdownComposer.create(MarkdownTheme.builder(base)
                .tokens(tokens.withPage(new PageTokens(page.pageSize(), page.margin(), page.contentWidth(), false)))
                .build());
        Out out = Out.of("Intro.\n\n## A heading cites[^a] two[^b]\n\nBody.\n\n[^a]: Note A.\n[^b]: Note B.\n", loose);
        out.wayBack("A heading cites", 1, 2);
    }

    /**
     * Table cells (a header cell, a right-aligned and a centred column) citing two fresh notes lay
     * out like the same cells citing one fresh note and one already anchored: the cell's node being
     * a bare section around its paragraph changes nothing on the page or in the DOCX table.
     */
    @Test
    void tableCellsWithTwoNotesKeepTheirLayout() {
        String table = "| Head[^%s] two[^%s] | Right | Centre |\n|------|-----:|:----:|\n"
                + "| a | right[^%s] two[^%s] | centre[^%s] two[^%s] |\n\nAfter.\n\n";
        String notes = "[^a]: A.\n[^b]: B.\n[^c]: C.\n[^d]: D.\n[^e]: E.\n[^f]: F.\n[^g]: G.\n[^h]: H.\n[^i]: I.\n";
        Out withAnchors = Out.of("Cites[^a][^b][^c].\n\n" + table.formatted("d", "e", "f", "g", "h", "i") + notes);
        Out without = Out.of("Cites[^a][^b][^c].\n\n" + table.formatted("d", "a", "f", "b", "h", "c") + notes);
        withAnchors.wayBack("Head", 4, 5);
        withAnchors.wayBack("right", 6, 7);
        withAnchors.wayBack("centre", 8, 9);
        assertThat(withAnchors.pdf().layoutBefore("Notes")).isEqualTo(without.pdf().layoutBefore("Notes"));
        assertThat(FootnoteOutputs.tableStructure(withAnchors.docx()))
                .isEqualTo(FootnoteOutputs.tableStructure(without.docx()));
    }

    /**
     * A heading that places notes' anchors keeps its slug, its contents entry and its outline
     * title, and the contents and a link to its slug still land on the heading itself.
     */
    @Test
    void aHeadingWithNotesKeepsItsSlugContentsEntryAndOutlineTitle() {
        Out out = Out.of("[TOC]\n\n# Top\n\nIntro.\n\n## A heading with a note[^a]\n\n"
                + "Body, and a link [back](#a-heading-with-a-note).\n\n## Another heading cites[^b] two[^c]\n\n"
                + "More body.\n\n[^a]: Note A.\n[^b]: Note B.\n[^c]: Note C.\n");
        out.wayBack("A heading with a note", 1);
        out.wayBack("Another heading cites", 2, 3);
        assertThat(out.pdf().outline).containsExactly("Top", "A heading with a note", "Another heading cites two");
        // the contents entry (drawn first) and the body's link both land on the heading's own line
        List<FootnoteOutputs.Spot> drawn = out.pdf().phrases("A heading with a note");
        assertThat(drawn).hasSize(2);
        FootnoteOutputs.Spot heading = drawn.get(1);
        for (FootnoteOutputs.Spot from : List.of(drawn.get(0), out.pdf().first("back"))) {
            FootnoteOutputs.Link link = out.pdf().linkOver(from);
            assertThat(link).as("link at %s", from).isNotNull();
            assertThat(link.targetPage()).isEqualTo(heading.page());
            assertThat(link.targetTop()).isBetween(heading.y(), heading.y() + 18);
        }
        assertThat(FootnoteOutputs.hyperlinkAnchors(out.docx()))
                .containsSubsequence("a_heading_with_a_note", "another_heading_cites_two", "a_heading_with_a_note");
        assertThat(FootnoteOutputs.bookmarkParagraphs(out.docx()))
                .containsEntry("a_heading_with_a_note", "A heading with a note[1]")
                .containsEntry("another_heading_cites_two", "Another heading cites[2] two[3]");
    }

    @Test
    void everyNoteOfATableCellLinksBackToIt() {
        Out out = Out.of("Intro.\n\n| Cell | Note |\n|------|-----:|\n| a cell | cites[^a] two[^b] |\n| b | c |\n\n"
                + "After.\n\n[^a]: Note A.\n[^b]: Note B.\n");
        out.wayBack("cites", 1, 2);
    }

    @Test
    void everyNoteOfATableCellWithThreeLinksBackToIt() {
        Out out = Out.of("Intro.\n\n| Cell | Note |\n|------|------|\n| a cell | cites[^a] two[^b] three[^c] |\n\n"
                + "After.\n\n[^a]: Note A.\n[^b]: Note B.\n[^c]: Note C.\n");
        out.wayBack("cites", 1, 2, 3);
    }

    @Test
    void everyNoteOfATightListItemLinksBackToIt() {
        Out out = Out.of("Intro.\n\n- First item.\n- A tight item cites[^a] two[^b] notes.\n- Third item.\n\n"
                + "After.\n\n[^a]: Note A.\n[^b]: Note B.\n");
        out.wayBack("A tight item", 1, 2);
    }

    @Test
    void everyNoteOfALooseListItemLinksBackToIt() {
        Out out = Out.of("Intro.\n\n- First item.\n\n- A loose item cites[^a] two[^b] notes.\n\n- Third item.\n\n"
                + "After.\n\n[^a]: Note A.\n[^b]: Note B.\n");
        out.wayBack("A loose item", 1, 2);
    }

    @Test
    void everyNoteOfANestedItemAndOfAnItemThatCitesFirstLinksBack() {
        Out out = Out.of("Intro.\n\n1. One item cites[^a] two[^b].\n2. Plain item.\n   - nested cites[^c] and[^d].\n\n"
                + "[^a]: A.\n[^b]: B.\n[^c]: C.\n[^d]: D.\n");
        // a DOCX ordered item carries its number as text before the item's own words
        for (int n : new int[]{1, 2}) {
            assertThat(wayBackProblem(out.pdf(), n, "One")).as("PDF note [%d]", n).isNull();
            assertThat(docxWayBackProblem(out.docx(), n, "1.One item")).as("DOCX note [%d]", n).isNull();
        }
        out.wayBack("nested", 3, 4);
    }

    @Test
    void everyNoteOfAQuoteLinksBackToIt() {
        Out out = Out.of("Intro.\n\n> A quote cites[^a] three[^b] notes[^c].\n\n[^a]: Note A.\n[^b]: Note B.\n[^c]: Note C.\n");
        out.wayBack("A quote cites", 1, 2, 3);
    }

    @Test
    void notesInsideEmphasisAndALinkLinkBack() {
        Out out = Out.of("Intro.\n\nA *stressed[^a]* word, a **strong[^b]** one and [a link[^c]](https://example.com).\n\n"
                + "[^a]: A.\n[^b]: B.\n[^c]: C.\n");
        out.wayBack("A stressed", 1, 2, 3);
    }

    @Test
    void aNoteCitedInAnotherNotesTextLinksBackToThatNote() {
        Out out = Out.of("Intro.\n\nA paragraph cites[^a] one note.\n\n"
                + "[^a]: Note A cites another[^b] note.\n[^b]: Note B, cited only in note A.\n");
        out.wayBack("A paragraph cites", 1);
        assertThat(wayBackProblem(out.pdf(), 2, "[1]")).isNull();
        assertThat(docxWayBackProblem(out.docx(), 2, "[1]")).isNull();
    }

    @Test
    void aNoteCitedTwiceLinksBackToItsFirstCiteAndNoAnchorIsPlacedTwice() {
        Out out = Out.of("Intro.\n\nThe first block cites[^a] the note.\n\n"
                + "The second block cites[^a] it again, and another[^b].\n\n[^a]: Note A.\n[^b]: Note B.\n");
        out.wayBack("The first block", 1);
        out.wayBack("The second block", 2);
        List<String> bookmarks = FootnoteOutputs.bookmarks(out.docx());
        assertThat(bookmarks).doesNotHaveDuplicates().contains("fnref_1", "fnref_2");
        // one way back per note in the PDF too: exactly two internal links leave the notes
        double notesTop = out.pdf().first("Notes").y();
        assertThat(out.pdf().links.stream().filter(l -> l.box().getUpperRightY() < notesTop)).hasSize(2);
    }

    @Test
    void aSplitParagraphAndListItemLinkEveryNoteBackToTheirTop() {
        StringBuilder md = new StringBuilder(filler(30));
        md.append("A split paragraph cites[^w] early.");
        md.append(" Many more filler words so this paragraph is split by the page edge.".repeat(70));
        md.append(" And cites[^x] late.\n\n- A split item cites[^y] early.");
        md.append(" Many more filler words so this item is split by the page edge.".repeat(70));
        md.append(" And cites[^z] late.\n\n[^w]: W.\n[^x]: X.\n[^y]: Y.\n[^z]: Z.\n");
        Out out = Out.of(md.toString());
        // the late cites are drawn on the block's next page: their way back is the block's top,
        // which is on the page before (the anchor is the block's, not the cite's)
        assertThat(out.pdf().first("[2]").page()).isGreaterThan(out.pdf().first("split").page());
        out.wayBack("A split paragraph", 1, 2);
        out.wayBack("A split item", 3, 4);
    }

    /**
     * Three fresh notes at the bottom of a page against the same paragraph whose first note is
     * fresh and whose other two already have their anchors: the paragraph carries an anchor of its
     * own in both, and only the bare sections around it for the second and third notes differ. (A
     * DOCX paragraph that carries a bookmark and one that does not may differ by a few twips of
     * space below them in the engine's export, so the twin keeps one on the paragraph.)
     */
    @ParameterizedTest
    @ValueSource(ints = {36, 38, 40, 42, 44})
    void aParagraphWithThreeNotesAtAPageBottomKeepsItsLayoutAndPagination(int fillers) {
        String paragraph = "A paragraph near the page bottom cites one[^%s] and then"
                + " words words words words words words words words words words words words two[^%s] and"
                + " words words words words words words words words words words words three[^%s] at its end.\n\nAfter it.\n\n";
        String notes = "[^a]: A.\n[^b]: B.\n[^c]: C.\n[^d]: D.\n[^e]: E.\n[^f]: F.\n";
        String fresh = "Cites[^a][^b][^c].\n\n" + filler(fillers) + paragraph.formatted("d", "e", "f") + notes;
        String placed = "Cites[^a][^b][^c].\n\n" + filler(fillers) + paragraph.formatted("d", "a", "b") + notes;
        Out withAnchors = Out.of(fresh);
        Out without = Out.of(placed);
        withAnchors.wayBack("A paragraph near", 4, 5, 6);
        assertThat(withAnchors.pdf().layoutBefore("Notes")).isEqualTo(without.pdf().layoutBefore("Notes"));
        assertThat(FootnoteOutputs.structureBeforeNotes(withAnchors.docx()))
                .isEqualTo(FootnoteOutputs.structureBeforeNotes(without.docx()));
    }

    /** A heading citing two fresh notes just before a page break stays with the block under it. */
    @ParameterizedTest
    @ValueSource(ints = {38, 40, 42, 44})
    void aHeadingWithTwoNotesBeforeAPageBreakStaysWithTheNextBlock(int fillers) {
        String body = "## A heading cites[^%s] two[^%s]\n\nThe block under the heading stays with it.\n\n";
        String notes = "[^a]: A.\n[^b]: B.\n[^c]: C.\n[^d]: D.\n";
        Out withAnchors = Out.of("Cites[^a][^b].\n\n" + filler(fillers) + body.formatted("c", "d") + notes);
        Out without = Out.of("Cites[^a][^b].\n\n" + filler(fillers) + body.formatted("a", "b") + notes);
        withAnchors.wayBack("A heading cites", 3, 4);
        assertThat(withAnchors.pdf().first("heading").page())
                .isEqualTo(withAnchors.pdf().first("block").page());
        assertThat(withAnchors.pdf().layoutBefore("Notes")).isEqualTo(without.pdf().layoutBefore("Notes"));
        assertThat(FootnoteOutputs.structureBeforeNotes(withAnchors.docx()))
                .isEqualTo(FootnoteOutputs.structureBeforeNotes(without.docx()));
    }
}
