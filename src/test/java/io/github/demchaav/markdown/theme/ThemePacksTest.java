package io.github.demchaav.markdown.theme;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.packs.AcademicTheme;
import io.github.demchaav.markdown.theme.packs.BusinessReportTheme;
import io.github.demchaav.markdown.theme.packs.GitHubTheme;
import io.github.demchaav.markdown.theme.packs.MinimalTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class ThemePacksTest {

    private static final String SAMPLE = """
            # Quarterly Review

            A **themeable** Markdown composer — the same content, *different* themes.

            - Revenue up
            - Costs down
            - [Details](https://example.com)

            > Design tokens drive the cosmetics; renderers drive the behaviour.

            | Metric  |  Q3 |  Q4 |
            |:--------|----:|----:|
            | Revenue | 120 | 140 |
            | Margin  | 18% | 22% |

            ```java
            MarkdownTheme theme = GitHubTheme.light();
            ```

            :::callout tip
            Derive a pack from the defaults and override only what differs.
            :::
            """;

    private static Map<String, MarkdownTheme> packs() {
        Map<String, MarkdownTheme> map = new LinkedHashMap<>();
        map.put("default-light", DefaultMarkdownTheme.light());
        map.put("github-light", GitHubTheme.light());
        map.put("github-dark", GitHubTheme.dark());
        map.put("academic", AcademicTheme.light());
        map.put("minimal", MinimalTheme.light());
        map.put("business-report", BusinessReportTheme.light());
        return map;
    }

    @Test
    void everyPackRendersTheSameContentToPdf() throws Exception {
        Path outDir = Path.of("preview", "themes");
        Files.createDirectories(outDir);

        for (Map.Entry<String, MarkdownTheme> entry : packs().entrySet()) {
            byte[] pdf = MarkdownComposer.create(entry.getValue()).render(SAMPLE).toPdfBytes();
            String header = new String(pdf, 0, Math.min(5, pdf.length), StandardCharsets.US_ASCII);
            assertThat(header).as("pack %s renders a PDF", entry.getKey()).isEqualTo("%PDF-");

            Path pdfFile = outDir.resolve(entry.getKey() + ".pdf");
            Files.write(pdfFile, pdf);
            renderFirstPagePng(pdfFile, outDir.resolve(entry.getKey() + ".png"));
        }
    }

    /**
     * Regenerates the README previews {@code assets/readme/theme-<key>.png}: page 1 of the
     * sample above at 110 dpi, one per pack. Run it before the showcase generator, whose page 4
     * embeds {@code theme-github-dark.png}. Opt-in (it writes into the repo):
     * <pre>./mvnw test -Dtest=ThemePacksTest#regeneratesTheReadmeThemePreviews -Dgcmd.regenerateThemePreviews=true -pl .</pre>
     */
    @Test
    @EnabledIfSystemProperty(named = "gcmd.regenerateThemePreviews", matches = "true")
    void regeneratesTheReadmeThemePreviews() throws Exception {
        Path readme = Path.of("assets", "readme");
        for (Map.Entry<String, MarkdownTheme> entry : packs().entrySet()) {
            BufferedImage page = MarkdownComposer.create(entry.getValue()).render(SAMPLE).toImage(0, 110);
            ImageIO.write(page, "PNG", readme.resolve("theme-" + entry.getKey() + ".png").toFile());
        }
    }

    private static void renderFirstPagePng(Path pdf, Path png) throws Exception {
        try (PDDocument doc = Loader.loadPDF(pdf.toFile())) {
            BufferedImage image = new PDFRenderer(doc).renderImageWithDPI(0, 110);
            ImageIO.write(image, "PNG", png.toFile());
        }
    }
}
