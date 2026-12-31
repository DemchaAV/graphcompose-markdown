package io.github.demchaav.markdown.footnotes;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.documentXml;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.hyperlinkAnchors;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.linkProblem;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.paragraphs;
import static io.github.demchaav.markdown.footnotes.FootnoteOutputs.wayBackProblem;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * A note that no citation placed an anchor for — cited only inside an image's alt text, or only
 * by a custom renderer that never asks for the anchor — keeps its number and its text, as plain
 * text with no link back: no PDF link to nowhere, and no DOCX hyperlink to a missing bookmark.
 */
class FootnoteWithoutCitationTest {

    private static final String ALT_ONLY = "Intro.\n\n![picture with a note[^a]](missing.png)\n\n"
            + "Text with an inline ![alt note[^b]](missing.png) image.\n\nA real citation[^c].\n\n"
            + "[^a]: Note A.\n[^b]: Note B.\n[^c]: Note C.\n";

    @Test
    void aNoteCitedOnlyInAnImagesAltTextHasNoLinkBackAndKeepsItsText() {
        MarkdownComposer.Rendered rendered = FootnoteWayBackTest.COMPOSER.render(ALT_ONLY);
        FootnoteOutputs.Pdf pdf = FootnoteOutputs.Pdf.read(rendered.toPdfBytes());
        String docx = documentXml(rendered.toDocxBytes());
        // the real citation numbers its note first; the two alt-only notes follow as [2] and [3]
        for (int n : new int[]{2, 3}) {
            // the number is drawn once, in the notes, with nothing linked over it
            assertThat(pdf.find("[" + n + "]")).hasSize(1);
            assertThat(pdf.linkOver(pdf.first("[" + n + "]"))).as("PDF link over note [%d]", n).isNull();
            assertThat(hyperlinkAnchors(docx)).doesNotContain("fnref_" + n);
        }
        assertThat(paragraphs(docx)).contains("[2]  Note A.", "[3]  Note B.");
        assertThat(pdf.find("Note A.")).hasSize(1);
        assertThat(pdf.find("Note B.")).hasSize(1);
        // the cited note still has its way back
        assertThat(wayBackProblem(pdf, 1, "A real citation")).isNull();
        assertThat(hyperlinkAnchors(docx)).contains("fnref_1");
        assertThat(linkProblem(docx)).isNull();
    }

    /**
     * A note cited only in the text of a note numbered after it is drawn before its citation's
     * anchor is placed; it still links back, to the citing note's paragraph — its first or a later
     * one. (Footnotes are numbered in document order, definitions included, so a definition written
     * before its body citation numbers the notes it cites first.)
     */
    @ParameterizedTest
    @ValueSource(strings = {
            "[^n]: N cites[^m].\n\nText[^n].\n\n[^m]: M.\n|[2]",
            "[^n]: N.\n\n    Its second paragraph cites[^m].\n\nText[^n].\n\n[^m]: M.\n|Its second paragraph"})
    void aNoteCitedOnlyInALaterNumberedNoteLinksBackToIt(String input) {
        String markdown = input.substring(0, input.indexOf('|'));
        String block = input.substring(input.indexOf('|') + 1);
        MarkdownComposer.Rendered rendered = FootnoteWayBackTest.COMPOSER.render(markdown);
        FootnoteOutputs.Pdf pdf = FootnoteOutputs.Pdf.read(rendered.toPdfBytes());
        String docx = documentXml(rendered.toDocxBytes());
        // note [1] (M) is drawn first in the notes; its marker jumps to the citing paragraph of note [2]
        FootnoteOutputs.Spot marker = pdf.find("[1]").get(0);
        FootnoteOutputs.Link back = pdf.linkOver(marker);
        assertThat(back).as("PDF link over note [1]").isNotNull();
        FootnoteOutputs.Spot citing = pdf.phrases(block).get(pdf.phrases(block).size() - 1);
        assertThat(back.targetPage()).isEqualTo(citing.page());
        assertThat(back.targetTop()).isBetween(citing.y(), citing.y() + 30);
        assertThat(FootnoteOutputs.docxWayBackProblem(docx, 1, block)).isNull();
        assertThat(linkProblem(docx)).isNull();
    }

    @Test
    void aNoteCitedOnlyByACustomRendererThatPlacesNoAnchorHasNoLinkBack() {
        // a paragraph renderer that never asks for footnote back-anchors
        MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .renderer(ParagraphNode.class, (node, host, ctx) ->
                        host.addParagraph(p -> p.rich(ctx.toRich(node.content(), ctx.paragraphInline()))))
                .build();
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme)
                .render("A paragraph cites[^a] two[^b] notes.\n\n[^a]: Note A.\n[^b]: Note B.\n");
        FootnoteOutputs.Pdf pdf = FootnoteOutputs.Pdf.read(rendered.toPdfBytes());
        String docx = documentXml(rendered.toDocxBytes());
        for (int n : new int[]{1, 2}) {
            java.util.List<FootnoteOutputs.Spot> drawn = pdf.find("[" + n + "]");
            assertThat(drawn).hasSize(2);
            // the cite still jumps to its note; the note's marker links nowhere
            assertThat(pdf.linkOver(drawn.get(0))).isNotNull();
            assertThat(pdf.linkOver(drawn.get(1))).as("PDF link over note [%d]", n).isNull();
            assertThat(hyperlinkAnchors(docx)).contains("fn_" + n).doesNotContain("fnref_" + n);
        }
        assertThat(linkProblem(docx)).isNull();
    }
}
