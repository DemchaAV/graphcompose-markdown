package io.github.demchaav.markdown.media;

import com.demcha.compose.document.style.DocumentInsets;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.media.ImageReadBack.Drawn;
import io.github.demchaav.markdown.media.ImageReadBack.Placed;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.PageTokens;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;

import java.awt.image.BufferedImage;
import java.util.List;

import static io.github.demchaav.markdown.media.ImageReadBack.docxImages;
import static io.github.demchaav.markdown.media.ImageReadBack.pdfImages;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Where local images are drawn and at what size, read back from the PDF (the image's drawing
 * matrix) and from the DOCX XML (the picture's extent against the picture's own pixels).
 *
 * <p>An image is drawn at its own size, one pixel to one point, and made smaller only to fit the
 * width it stands in and the height of the page's text area, by one scale for both sides: a
 * small image is never enlarged and no empty box is left around a wide one.</p>
 */
class ImageLayoutTest {

    private static final MarkdownTheme THEME = MarkdownTheme.builder(DefaultMarkdownTheme.light())
            .imageResolver(new DefaultImageResolver(ImageReadBack.IMAGES))
            .build();
    private static final MarkdownComposer COMPOSER = MarkdownComposer.create(THEME);
    private static final PageTokens PAGE = THEME.tokens().page();
    private static final double CONTENT_WIDTH = PAGE.contentWidth();
    private static final double TEXT_HEIGHT =
            PAGE.pageSize().height() - PAGE.margin().top() - PAGE.margin().bottom();
    private static final double BODY_SIZE = THEME.tokens().typography().bodySize();

    private static byte[] pdf(String markdown) {
        return COMPOSER.render(markdown).toPdfBytes();
    }

    private static byte[] docx(String markdown) {
        return COMPOSER.render(markdown).toDocxBytes();
    }

    private static Drawn onlyPdfImage(byte[] pdf) {
        List<Drawn> images = pdfImages(pdf);
        assertThat(images).hasSize(1);
        return images.get(0);
    }

    private static Placed onlyDocxImage(byte[] docx) {
        List<Placed> images = docxImages(docx);
        assertThat(images).hasSize(1);
        return images.get(0);
    }

    @Test
    void aSmallImageKeepsItsOwnSize() {
        String markdown = "![GitHub logo](small.png)\n";

        Drawn drawn = onlyPdfImage(pdf(markdown));
        Placed placed = onlyDocxImage(docx(markdown));

        assertThat(drawn.pixelWidth()).isEqualTo(32);
        assertThat(drawn.width()).isCloseTo(32.0, within(0.01));
        assertThat(drawn.height()).isCloseTo(32.0, within(0.01));
        assertThat(placed.pixelWidth()).isEqualTo(32);
        assertThat(placed.width()).isCloseTo(32.0, within(0.01));
        assertThat(placed.height()).isCloseTo(32.0, within(0.01));
    }

    @Test
    void aWideImageFitsTheTextWidthWithItsProportionsAndNoSpaceAroundIt() {
        String markdown = "Above the picture.\n\n![Landscape](landscape.png)\n\nBelow the picture.\n";

        byte[] pdf = pdf(markdown);
        Drawn drawn = onlyPdfImage(pdf);
        assertThat(drawn.width()).isCloseTo(CONTENT_WIDTH, within(0.01));
        assertThat(drawn.height()).isCloseTo(CONTENT_WIDTH * 750 / 1200, within(0.01));
        assertThat(drawn.x()).isCloseTo(PAGE.margin().left(), within(0.01));
        // The old renderer reserved a square box as tall as it is wide: 90 pt above and below.
        double[] above = ImageReadBack.pdfLine(pdf, "Above the picture.");
        double[] below = ImageReadBack.pdfLine(pdf, "Below the picture.");
        assertThat(above[1] - drawn.top()).isBetween(0.0, 24.0);
        assertThat(drawn.y() - (below[1] + below[2])).isBetween(0.0, 24.0);

        byte[] docx = docx(markdown);
        Placed placed = onlyDocxImage(docx);
        assertThat(placed.width()).isCloseTo(CONTENT_WIDTH, within(0.01));
        assertThat(placed.height()).isCloseTo(CONTENT_WIDTH * 750 / 1200, within(0.01));
        List<Element> paragraphs = ImageReadBack.paragraphs(docx);
        Element picture = paragraphs.get(placed.paragraph());
        int spaceAbove = ImageReadBack.spacing(paragraphs.get(placed.paragraph() - 1), "after")
                + ImageReadBack.spacing(picture, "before");
        int spaceBelow = ImageReadBack.spacing(picture, "after")
                + ImageReadBack.spacing(paragraphs.get(placed.paragraph() + 1), "before");
        assertThat(spaceAbove).as("twentieths of a point above").isLessThan(480);
        assertThat(spaceBelow).as("twentieths of a point below").isLessThan(480);
    }

    @Test
    void aSquareImageWiderThanTheTextIsShrunkToItsWidth() {
        String markdown = "![Square](square.png)\n";
        // 400 px fits; render it in a narrower page to make it the wider one
        MarkdownTheme narrow = MarkdownTheme.builder(THEME)
                .tokens(THEME.tokens().withPage(new PageTokens(PAGE.pageSize(),
                        new DocumentInsets(56, 150, 56, 150),
                        PAGE.pageSize().width() - 300 - 1)))
                .build();
        Outputs rendered = new Outputs(MarkdownComposer.create(narrow).render(markdown));

        Drawn drawn = onlyPdfImage(rendered.pdf);
        Placed placed = onlyDocxImage(rendered.docx);
        double width = PAGE.pageSize().width() - 300 - 1;
        assertThat(drawn.width()).isCloseTo(width, within(0.01));
        assertThat(drawn.height()).isCloseTo(width, within(0.01));
        assertThat(placed.width()).isCloseTo(width, within(0.01));
        assertThat(placed.height()).isCloseTo(width, within(0.01));
    }

    @Test
    void anImageTallerThanThePageIsShrunkToTheTextHeightOnOnePage() {
        String markdown = "![Tall](tall.png)\n";

        byte[] pdf = pdf(markdown);
        Drawn drawn = onlyPdfImage(pdf);
        Placed placed = onlyDocxImage(docx(markdown));

        assertThat(ImageReadBack.pdfPages(pdf)).isEqualTo(1);
        assertThat(drawn.height()).isCloseTo(TEXT_HEIGHT, within(0.01));
        assertThat(drawn.width()).isCloseTo(TEXT_HEIGHT * 200 / 2000, within(0.01));
        assertThat(drawn.y()).isGreaterThanOrEqualTo(PAGE.margin().bottom() - 0.01);
        assertThat(placed.height()).isCloseTo(TEXT_HEIGHT, within(0.01));
        assertThat(placed.width()).isCloseTo(TEXT_HEIGHT * 200 / 2000, within(0.01));
    }

    @Test
    void jpegAndTransparentPngAreDrawnAtTheirOwnSizeWithTransparencyKept() {
        String markdown = "![Photo](photo.jpg)\n\n![Transparent](transparent.png)\n";

        List<Drawn> drawn = pdfImages(pdf(markdown));
        List<Placed> placed = docxImages(docx(markdown));

        assertThat(drawn).extracting(Drawn::pixelWidth).containsExactly(300, 200);
        assertThat(drawn.get(0).width()).isCloseTo(300.0, within(0.01));
        assertThat(drawn.get(0).height()).isCloseTo(200.0, within(0.01));
        assertThat(drawn.get(1).width()).isCloseTo(200.0, within(0.01));
        assertThat(drawn.get(1).height()).isCloseTo(100.0, within(0.01));
        assertThat(drawn.get(0).softMask()).isFalse();
        assertThat(drawn.get(1).softMask()).as("the PNG's alpha channel becomes a soft mask").isTrue();

        assertThat(placed).extracting(Placed::width).containsExactly(300.0, 200.0);
        assertThat(placed).extracting(Placed::height).containsExactly(200.0, 100.0);
    }

    @Test
    void theDocxKeepsTheTransparentPngAsItIs() {
        byte[] docx = docx("![Transparent](transparent.png)\n");

        byte[] media = ImageReadBack.parts(docx).entrySet().stream()
                .filter(e -> e.getKey().startsWith("word/media/")).findFirst().orElseThrow().getValue();
        BufferedImage picture = ImageReadBack.read(media);
        assertThat(media).isEqualTo(ImageReadBack.bytes("transparent.png"));
        assertThat(picture.getColorModel().hasAlpha()).isTrue();
    }

    @Test
    void imagesInAListStayInsideTheListAndKeepTheirSize() {
        String markdown = "- ![Landscape](landscape.png)\n- ![Small](small.png)\n";

        // The DOCX draws the bullets as small pictures too: keep only the two images.
        List<Drawn> drawn = pdfImages(pdf(markdown)).stream()
                .filter(d -> d.pixelWidth() == 1200 || d.pixelWidth() == 32).toList();
        List<Placed> placed = docxImages(docx(markdown)).stream()
                .filter(p -> p.pixelWidth() == 1200 || p.pixelWidth() == 32).toList();
        assertThat(drawn).extracting(Drawn::pixelWidth).containsExactly(1200, 32);
        assertThat(placed).extracting(Placed::pixelWidth).containsExactly(1200, 32);

        Drawn wide = drawn.get(0);
        assertThat(wide.x()).isGreaterThan(PAGE.margin().left() + 5);
        assertThat(wide.x() + wide.width()).isLessThanOrEqualTo(PAGE.margin().left() + CONTENT_WIDTH + 0.01);
        assertThat(wide.width() / wide.height()).isCloseTo(1200.0 / 750, within(0.001));
        assertThat(drawn.get(1).width()).isCloseTo(32.0, within(0.01));
        assertThat(placed.get(0).width()).isLessThan(CONTENT_WIDTH - 5).isCloseTo(wide.width(), within(0.01));
        assertThat(placed.get(0).width() / placed.get(0).height()).isCloseTo(1200.0 / 750, within(0.001));
        assertThat(placed.get(1).width()).isCloseTo(32.0, within(0.01));
    }

    @Test
    void anImageInATableCellIsDrawnAtLineHeightInsideTheTable() {
        String markdown = "| Logo | Name |\n|---|---|\n| ![Landscape](landscape.png) | Wide |\n";

        Drawn drawn = onlyPdfImage(pdf(markdown));
        Placed placed = onlyDocxImage(docx(markdown));

        assertThat(drawn.height()).isCloseTo(BODY_SIZE, within(0.01));
        assertThat(drawn.width()).isCloseTo(BODY_SIZE * 1200 / 750, within(0.01));
        assertThat(drawn.x()).isGreaterThan(PAGE.margin().left());
        assertThat(placed.height()).isCloseTo(BODY_SIZE, within(0.01));
    }

    @Test
    void anInlineImageIsDrawnAtLineHeightButNeverEnlarged() {
        String markdown = "A ![tiny](tiny.png) and a ![small](small.png) in a line.\n";

        List<Drawn> drawn = pdfImages(pdf(markdown));
        List<Placed> placed = docxImages(docx(markdown));

        assertThat(drawn).extracting(Drawn::pixelWidth).containsExactly(8, 32);
        assertThat(drawn.get(0).width()).isCloseTo(8.0, within(0.01));
        assertThat(drawn.get(0).height()).isCloseTo(8.0, within(0.01));
        assertThat(drawn.get(1).height()).isCloseTo(BODY_SIZE, within(0.01));
        assertThat(placed.get(0).width()).isCloseTo(8.0, within(0.01));
        assertThat(placed.get(1).height()).isCloseTo(BODY_SIZE, within(0.01));
    }

    @Test
    void aPageTallImageInAQuoteOrAListStaysWholeInsideThePage() {
        // The container's own padding is not taken from the height, so the image may move to
        // the next page; it is never cut, stretched or drawn past the page's margins.
        for (String markdown : List.of("> ![Tall](tall.png)\n", "- ![Tall](tall.png)\n")) {
            Drawn drawn = onlyPdfImage(pdf(markdown));
            // the DOCX draws the list's bullet as a small picture too
            Placed placed = docxImages(docx(markdown)).stream()
                    .filter(p -> p.pixelWidth() == 200).findFirst().orElseThrow();

            assertThat(drawn.height()).as(markdown).isCloseTo(TEXT_HEIGHT, within(0.01));
            assertThat(drawn.width() / drawn.height()).as(markdown).isCloseTo(200.0 / 2000, within(0.0001));
            assertThat(drawn.y()).as(markdown).isGreaterThanOrEqualTo(PAGE.margin().bottom() - 0.01);
            assertThat(drawn.top()).as(markdown)
                    .isLessThanOrEqualTo(PAGE.pageSize().height() - PAGE.margin().top() + 0.01);
            assertThat(placed.height()).as(markdown).isCloseTo(TEXT_HEIGHT, within(0.01));
        }
    }

    @Test
    void thePdfIsNotTaggedSoItCarriesNoAltText() {
        // Stated, not wished for: the engine writes no structure tree, so a PDF image has no /Alt.
        assertThat(ImageReadBack.pdfTagged(pdf("![GitHub logo](small.png)\n"))).isFalse();
    }

    /** Both outputs of one render. */
    private record Outputs(byte[] pdf, byte[] docx) {
        Outputs(MarkdownComposer.Rendered rendered) {
            this(rendered.toPdfBytes(), rendered.toDocxBytes());
        }
    }
}
