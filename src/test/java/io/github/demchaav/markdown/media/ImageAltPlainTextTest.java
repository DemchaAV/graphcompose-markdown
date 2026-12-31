package io.github.demchaav.markdown.media;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.diagnostics.UnavailableImage;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.ImageNode;
import io.github.demchaav.markdown.render.TocEntry;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.FootnoteRefRun;
import io.github.demchaav.markdown.model.inline.ImageRun;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.render.InlineRenderer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An image's alt text in the model is plain text: what Markdown makes of the alt, without its
 * formatting, taken from flexmark's own parse of the alt in the document. Reading it has no side
 * effect on the document: no footnote is cited, no second picture is added, no block is started.
 */
class ImageAltPlainTextTest {

    private static final MarkdownComposer COMPOSER = MarkdownComposer.create(MarkdownTheme
            .builder(DefaultMarkdownTheme.light()).imageResolver(new DefaultImageResolver(ImageReadBack.IMAGES)).build());

    private static MarkdownDocument model(String markdown) {
        return new FlexmarkAstMapper().map(new FlexmarkMarkdownParser().parse(markdown));
    }

    /** The alt texts of the document's images, block and inline, in order. */
    private static List<String> alts(String markdown) {
        List<String> out = new ArrayList<>();
        for (MarkdownNode block : model(markdown).blocks()) {
            if (block instanceof ImageNode image) {
                out.add(image.alt());
            } else if (block instanceof ParagraphNode paragraph) {
                for (InlineNode inline : paragraph.content()) {
                    if (inline instanceof ImageRun image) {
                        out.add(image.alt());
                    }
                }
            }
        }
        return out;
    }

    /** The plain text of a one-paragraph document, as ordinary text, formatting left out. */
    private static String text(String markdown) {
        return new InlineRenderer().plainText(((ParagraphNode) model(markdown).blocks().get(0)).content());
    }

    @Test
    void blockInlineAndReferenceImagesGiveThePlainText() {
        assertThat(alts("![a **b** `c` [d](https://u.example)](x.png)\n\n"
                + "Inline ![a _b_ ~~c~~](x.png) and ![a **b**][r].\n\n[r]: x.png\n"))
                .containsExactly("a b c d", "a b c", "a b");
    }

    @Test
    void escapesAndEntitiesGiveTheirCharacters() {
        assertThat(alts("A ![a \\* b](x.png), ![Q&amp;A](x.png) and ![A &copy; B](x.png).\n"))
                .containsExactly("a * b", "Q&A", "A © B");
    }

    @Test
    void underscoresAndStarsGiveWhatOrdinaryTextGives() {
        assertThat(alts("A ![my_file_name.png](x.png) and ![2*3*4](x.png).\n"))
                .containsExactly(text("my_file_name.png"), text("2*3*4"));
        assertThat(text("my_file_name.png")).isEqualTo("my_file_name.png");
        assertThat(text("2*3*4")).isEqualTo("234");
    }

    @Test
    void aFootnoteReferenceInAnAltTextShiftsNoRealNumber() {
        MarkdownDocument document = model("A ![x [^a] y](x.png) then real[^b].\n\n[^a]: one\n[^b]: two\n");

        assertThat(alts("A ![x [^a] y](x.png) then real[^b].\n\n[^a]: one\n[^b]: two\n")).containsExactly("x [^a] y");
        ParagraphNode paragraph = (ParagraphNode) document.blocks().get(0);
        assertThat(paragraph.content()).filteredOn(FootnoteRefRun.class::isInstance)
                .containsExactly(new FootnoteRefRun(1));
        FootnotesNode notes = (FootnotesNode) document.blocks().get(1);
        assertThat(notes.definitions()).containsExactly(
                new FootnoteDefinitionNode(1, List.of(new ParagraphNode(List.of(new TextRun("two"))))),
                new FootnoteDefinitionNode(2, List.of(new ParagraphNode(List.of(new TextRun("one"))))));
    }

    @Test
    void aNoteCitedOnlyInAnAltTextIsKeptAfterEveryCitedNote() {
        // A definition nobody cites is left out without a word, so a note cited only in an alt
        // text is kept: numbered after every note the text cites, so no real number moves.
        String markdown = "Only ![x [^a] y](x.png) here, real[^b] and[^c].\n\n[^a]: one\n[^b]: two\n[^c]: three\n";
        MarkdownDocument document = model(markdown);

        assertThat(((ParagraphNode) document.blocks().get(0)).content()).filteredOn(FootnoteRefRun.class::isInstance)
                .containsExactly(new FootnoteRefRun(1), new FootnoteRefRun(2));
        assertThat(((FootnotesNode) document.blocks().get(1)).definitions()).containsExactly(
                new FootnoteDefinitionNode(1, List.of(new ParagraphNode(List.of(new TextRun("two"))))),
                new FootnoteDefinitionNode(2, List.of(new ParagraphNode(List.of(new TextRun("three"))))),
                new FootnoteDefinitionNode(3, List.of(new ParagraphNode(List.of(new TextRun("one"))))));
        MarkdownComposer.Rendered rendered = COMPOSER.render(markdown.replace("x.png", "small.png"));
        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(ImageReadBack.pdfText(rendered.toPdfBytes())).contains("[1]  two", "[2]  three", "[3]  one");
        assertThat(ImageReadBack.docxText(rendered.toDocxBytes())).contains("[1]  two", "[2]  three", "[3]  one");
    }

    @Test
    void aDefinitionNobodyCitesIsStillLeftOut() {
        assertThat(model("Text.\n\n[^lost]: never shown\n").blocks()).noneMatch(FootnotesNode.class::isInstance);
    }

    @Test
    void aNoteCitedInTheTextAndInAnAltTextKeepsItsNumber() {
        MarkdownDocument document = model("real[^a] and ![x [^a] y](x.png)\n\n[^a]: one\n");
        assertThat(alts("real[^a] and ![x [^a] y](x.png)\n\n[^a]: one\n")).containsExactly("x [^a] y");
        assertThat(((ParagraphNode) document.blocks().get(0)).content()).contains(new FootnoteRefRun(1));
        assertThat(((FootnotesNode) document.blocks().get(1)).definitions()).hasSize(1);
    }

    @Test
    void aReferenceLinkInAnAltTextKeepsItsText() {
        assertThat(alts("![see [the docs][d] and [missing][none]](x.png)\n\n[d]: https://d.example\n"))
                .containsExactly("see the docs and [missing][none]");
    }

    @Test
    void anImageInsideAnAltTextGivesItsOwnAltTextAndNoSecondPicture() {
        assertThat(alts("![outer ![inner](y.png) end](x.png)\n")).containsExactly("outer inner end");
        assertThat(ImageReadBack.docxImages(COMPOSER.render("![outer ![inner](tiny.png) end](small.png)\n")
                .toDocxBytes())).extracting(ImageReadBack.Placed::descr).containsExactly("outer inner end");
    }

    @Test
    void anAltTextThatStartsLikeABlockStaysThatText() {
        assertThat(alts("![# x](x.png)\n\n![- x](x.png)\n\n![1. x](x.png)\n\n![> x](x.png)\n"))
                .containsExactly("# x", "- x", "1. x", "> x");
    }

    @Test
    void anEmojiShortcodeInAnAltTextStaysItsShortcodeAsInAHeading() {
        assertThat(alts("![go :rocket: :nosuchcode:](x.png)\n")).containsExactly("go :rocket: :nosuchcode:");
        assertThat(alts("![Launch 🚀 day](x.png)\n")).containsExactly("Launch 🚀 day");
    }

    @Test
    void aBlockImageThatCannotBeShownWithAnEmojiShortcodeInItsAltTextShowsTheShortcode() {
        // The text in place of a block image is drawn in the body face, which holds no emoji;
        // the shortcode is text it can draw, so nothing is missing.
        MarkdownComposer.Rendered rendered = COMPOSER.render("![go :rocket:](missing.png)\n");

        assertThat(rendered.diagnostics()).filteredOn(UnavailableImage.class::isInstance)
                .extracting(d -> ((UnavailableImage) d).alt()).containsExactly("go :rocket:");
        assertThat(rendered.diagnostics()).noneMatch(MissingGlyph.class::isInstance);
        assertThat(ImageReadBack.pdfText(rendered.toPdfBytes())).contains("[go :rocket:]");
    }

    @Test
    void aHeadingWithAShownEmojiAltImageKeepsItsSlugAndPassesStrictMode() {
        // As on develop: no diagnostic, strict mode accepts it, the slug and contents title read
        // the shortcode (an emoji character there would be drawn as a missing glyph).
        String markdown = "[TOC]\n\n# Launch ![:rocket:](tiny.png)\n";
        List<String> slugs = new ArrayList<>();
        List<TocEntry> toc = new ArrayList<>();
        MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .imageResolver(new DefaultImageResolver(ImageReadBack.IMAGES))
                .renderer(HeadingNode.class, (node, host, ctx) -> {
                    slugs.add(ctx.headingSlug(node));
                    toc.addAll(ctx.tocEntries());
                })
                .build();
        MarkdownComposer.create(theme).render(markdown).toPdfBytes();
        assertThat(slugs).containsExactly("launch-rocket");
        assertThat(toc).extracting(TocEntry::text).containsExactly("Launch :rocket:");

        MarkdownComposer.Rendered rendered = COMPOSER.render(markdown);
        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(ImageReadBack.pdfText(rendered.toPdfBytes())).contains("Launch :rocket:");
        MarkdownComposer strict = MarkdownComposer.builder().theme(MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .imageResolver(new DefaultImageResolver(ImageReadBack.IMAGES)).build()).strictMode(true).build();
        assertThat(strict.render(markdown).toPdfBytes()).isNotEmpty();
    }

    @Test
    void aTabInAnAltTextBecomesASpace() {
        assertThat(alts("![tab\there](x.png)\n\nA ![in\tline](x.png) b\n")).containsExactly("tab here", "in line");
    }

    @Test
    void aHeadingWithAnImageTakesItsSlugAndContentsTitleFromThePlainAltText() {
        List<String> slugs = new ArrayList<>();
        List<TocEntry> toc = new ArrayList<>();
        MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .imageResolver(new DefaultImageResolver(ImageReadBack.IMAGES))
                .renderer(HeadingNode.class, (node, host, ctx) -> {
                    slugs.add(ctx.headingSlug(node));
                    if (toc.isEmpty()) {
                        toc.addAll(ctx.tocEntries());
                    }
                })
                .build();
        MarkdownComposer.create(theme).render("# Docs ![Q&amp;A **b**](tiny.png)\n").toPdfBytes();

        assertThat(slugs).containsExactly("docs-qa-b");
        assertThat(toc).extracting(TocEntry::text).containsExactly("Docs Q&A b");
    }

    @Test
    void anUndefinedReferenceImageStaysItsLiteralText() {
        MarkdownDocument document = model("A ![a **b**][none] b\n");
        assertThat(((ParagraphNode) document.blocks().get(0)).content())
                .containsExactly(new TextRun("A "), new TextRun("![a **b**][none]"), new TextRun(" b"));
    }

    @Test
    void anImageThatCannotBeShownShowsAndReportsThePlainAltText() {
        MarkdownComposer.Rendered rendered = COMPOSER.render("Before.\n\n![a **b** &amp; [d](https://u.example)](missing.png)"
                + "\n\nInline ![a **b** \\* `c`](gone.png) here.\n");

        assertThat(rendered.diagnostics()).filteredOn(UnavailableImage.class::isInstance)
                .extracting(d -> ((UnavailableImage) d).alt())
                .containsExactly("a b & d", "a b * c");
        String pdf = ImageReadBack.pdfText(rendered.toPdfBytes());
        String docx = ImageReadBack.docxText(rendered.toDocxBytes());
        assertThat(pdf).contains("[a b & d]", "Inline a b * c here.").doesNotContain("**");
        assertThat(docx).contains("[a b & d]", "Inline a b * c here.").doesNotContain("**");
    }
}
