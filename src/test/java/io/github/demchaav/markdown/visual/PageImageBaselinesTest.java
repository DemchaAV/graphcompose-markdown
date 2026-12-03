package io.github.demchaav.markdown.visual;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.FontMapper;
import org.apache.pdfbox.pdmodel.font.FontMappers;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The comparison's own rules, on small images and PDFs made here. */
class PageImageBaselinesTest {

    @TempDir
    Path baselines;

    @TempDir
    Path diffs;

    private PageImageBaselines checking() {
        return new PageImageBaselines(baselines, diffs, false);
    }

    @Test
    void aMatchingDocumentPassesAndEmptiesTheOldReviewImages() throws IOException {
        save("doc-page-0.png", plain(Color.WHITE));
        Path old = Files.createDirectories(diffs.resolve("doc")).resolve("doc-page-0.diff.png");
        Files.write(old, new byte[]{1});

        checking().assertMatches("doc", List.of(plain(Color.WHITE)));

        assertThat(diffs.resolve("doc")).doesNotExist();
    }

    @Test
    void aChannelMayMoveByTheToleranceButNotMore() throws IOException {
        save("doc-page-0.png", plain(new Color(100, 100, 100)));

        checking().assertMatches("doc", List.of(withPixel(new Color(100, 100, 100), new Color(106, 100, 100))));
        assertThatThrownBy(() -> checking().assertMatches("doc",
                List.of(withPixel(new Color(100, 100, 100), new Color(107, 100, 100)))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("page 1 (doc-page-0.png): size=20x20 mismatched=1/400 maxDelta=7");
    }

    @Test
    void aFailureWritesTheReviewImagesUnderTheDiffFolderOnly() throws IOException {
        save("doc-page-0.png", plain(Color.WHITE));
        Map<String, Long> before = listing(baselines);

        assertThatThrownBy(() -> checking().assertMatches("doc", List.of(withPixel(Color.WHITE, Color.BLACK))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("images in " + diffs.resolve("doc"))
                .hasMessageContaining("-Dgraphcompose.visual.approve=true");

        assertThat(listing(diffs.resolve("doc"))).containsOnlyKeys(
                "doc-page-0.expected.png", "doc-page-0.actual.png", "doc-page-0.diff.png");
        assertThat(listing(baselines)).isEqualTo(before);
    }

    @Test
    void fewerPagesThanBaselinesFail() throws IOException {
        save("doc-page-0.png", plain(Color.WHITE));
        save("doc-page-1.png", plain(Color.WHITE));

        assertThatThrownBy(() -> checking().assertMatches("doc", List.of(plain(Color.WHITE))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("doc has 2 baseline page(s) but 1 page(s) were rendered")
                .hasMessageContaining("page 2 (doc-page-1.png): not rendered");
        assertThat(diffs.resolve("doc").resolve("doc-page-1.expected.png")).exists();
    }

    @Test
    void morePagesThanBaselinesFail() throws IOException {
        save("doc-page-0.png", plain(Color.WHITE));

        assertThatThrownBy(() -> checking().assertMatches("doc", List.of(plain(Color.WHITE), plain(Color.WHITE))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("doc has 1 baseline page(s) but 2 page(s) were rendered")
                .hasMessageContaining("page 2 (doc-page-1.png): no baseline");
        assertThat(diffs.resolve("doc").resolve("doc-page-1.actual.png")).exists();
    }

    @Test
    void aGapInTheBaselinePagesFails() throws IOException {
        save("doc-page-0.png", plain(Color.WHITE));
        save("doc-page-2.png", plain(Color.WHITE));

        assertThatThrownBy(() -> checking().assertMatches("doc",
                List.of(plain(Color.WHITE), plain(Color.WHITE), plain(Color.WHITE))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("the baselines skip a page number: found [0, 2]");
    }

    @Test
    void approveRewritesThePagesAndDeletesStaleOnesOfThatNameOnly() throws IOException {
        save("doc-page-0.png", plain(Color.WHITE));
        save("doc-page-1.png", plain(Color.WHITE));
        save("doc-page-2.png", plain(Color.WHITE));
        save("other-page-5.png", plain(Color.WHITE));

        new PageImageBaselines(baselines, diffs, true).assertMatches("doc", List.of(plain(Color.BLACK), plain(Color.RED)));

        assertThat(listing(baselines)).containsOnlyKeys("doc-page-0.png", "doc-page-1.png", "other-page-5.png");
        checking().assertMatches("doc", List.of(plain(Color.BLACK), plain(Color.RED)));
    }

    @Test
    void anUnreadableBaselineFailsByName() throws IOException {
        Files.write(baselines.resolve("doc-page-0.png"), new byte[]{1, 2, 3});

        assertThatThrownBy(() -> checking().assertMatches("doc", List.of(plain(Color.WHITE))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("page 1 (doc-page-0.png): the baseline is not a readable PNG");
    }

    @Test
    void aPageOfAnotherSizeFailsWithBothSizes() throws IOException {
        save("doc-page-0.png", plain(Color.WHITE));

        assertThatThrownBy(() -> checking().assertMatches("doc",
                List.of(new BufferedImage(21, 20, BufferedImage.TYPE_INT_RGB))))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("page 1 (doc-page-0.png): 20x20 vs 21x20");
        assertThat(listing(diffs.resolve("doc"))).containsOnlyKeys(
                "doc-page-0.expected.png", "doc-page-0.actual.png");
    }

    @Test
    void aZeroPaddedPageNumberIsNotABaseline() throws IOException {
        save("doc-page-0.png", plain(Color.WHITE));
        save("doc-page-01.png", plain(Color.BLACK));

        checking().assertMatches("doc", List.of(plain(Color.WHITE)));
    }

    @Test
    void aBadNameIsRejected() {
        assertThatThrownBy(() -> checking().assertMatches("../doc", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void helveticaAndCourierAreDrawnFromThePinnedFilesAndTheMapperIsPutBack() throws IOException {
        byte[] pdf = pdfWith(Standard14Fonts.FontName.HELVETICA_BOLD, Standard14Fonts.FontName.COURIER_OBLIQUE);
        FontMapper before = FontMappers.instance();
        PageImageBaselines baselines = checking();

        baselines.render(pdf);

        assertThat(baselines.lastFonts().served()).containsOnly(
                Map.entry("Helvetica-Bold", "/fonts/google/ptsans/PT_Sans-Web-Bold.ttf"),
                Map.entry("Courier-Oblique", "/fonts/google/cousine/Cousine-Italic.ttf"));
        assertThat(baselines.lastFonts().unmapped()).isEmpty();
        assertThat(FontMappers.instance()).isSameAs(before);
    }

    @Test
    void theMapperIsPutBackWhenRasterisingFails() {
        FontMapper before = FontMappers.instance();

        assertThatThrownBy(() -> PinnedBase14Fonts.during(() -> {
            assertThat(FontMappers.instance()).isInstanceOf(PinnedBase14Fonts.class);
            throw new IOException("broken");
        }, log -> {
        })).isInstanceOf(IOException.class);
        assertThat(FontMappers.instance()).isSameAs(before);
    }

    @Test
    void aFontWithNoPinnedFileFails() throws IOException {
        byte[] pdf = pdfWith(Standard14Fonts.FontName.TIMES_ROMAN);

        assertThatThrownBy(() -> checking().render(pdf))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("[Times-Roman]");
    }

    // ---------------------------------------------------------------- helpers

    private static BufferedImage plain(Color color) {
        BufferedImage image = new BufferedImage(20, 20, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < 20; y++) {
            for (int x = 0; x < 20; x++) {
                image.setRGB(x, y, color.getRGB());
            }
        }
        return image;
    }

    private static BufferedImage withPixel(Color background, Color pixel) {
        BufferedImage image = plain(background);
        image.setRGB(7, 7, pixel.getRGB());
        return image;
    }

    private void save(String file, BufferedImage image) throws IOException {
        ImageIO.write(image, "png", baselines.resolve(file).toFile());
    }

    /** File name to size, for a folder that may not exist. */
    private static Map<String, Long> listing(Path dir) throws IOException {
        Map<String, Long> out = new TreeMap<>();
        if (!Files.isDirectory(dir)) {
            return out;
        }
        try (Stream<Path> files = Files.list(dir)) {
            for (Path file : files.toList()) {
                out.put(file.getFileName().toString(), Files.size(file));
            }
        }
        return out;
    }

    /** One page with a line of text in each of {@code fonts}, none embedded. */
    private static byte[] pdfWith(Standard14Fonts.FontName... fonts) throws IOException {
        try (PDDocument document = new PDDocument()) {
            PDPage page = new PDPage(PDRectangle.A6);
            document.addPage(page);
            try (PDPageContentStream text = new PDPageContentStream(document, page)) {
                float y = 250;
                for (Standard14Fonts.FontName font : fonts) {
                    text.beginText();
                    text.setFont(new PDType1Font(font), 12);
                    text.newLineAtOffset(20, y);
                    text.showText("Hamburgefonstiv 0123");
                    text.endText();
                    y -= 20;
                }
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }
}
