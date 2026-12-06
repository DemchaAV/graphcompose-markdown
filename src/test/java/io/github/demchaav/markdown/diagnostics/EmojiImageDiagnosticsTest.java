package io.github.demchaav.markdown.diagnostics;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.extension.ClasspathEmojiResolver;
import io.github.demchaav.markdown.extension.EmojiResolver;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.EmojiRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * An emoji whose resolver bytes cannot be shown (damaged, cut short or empty) is treated as an
 * emoji the resolver lacks — every output shows what it shows for one — and is reported as an
 * {@link UnavailableImage} named by its shortcode, so strict mode refuses it. An emoji the
 * resolver simply lacks is not reported.
 */
class EmojiImageDiagnosticsTest {

    private static final byte[] PNG = png();
    private static final byte[] CORRUPT = "not a picture at all".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] CUT_SHORT = Arrays.copyOf(PNG, 40);
    private static final byte[] EMPTY = new byte[0];

    /** Shortcodes the optional emoji set does not hold, so the fallback is the text itself. */
    private static final Map<String, byte[]> SET = Map.of(
            "brokenpng", CORRUPT,
            "cutpng", CUT_SHORT,
            "emptypng", EMPTY,
            "goodpng", PNG);

    private static MarkdownTheme theme(EmojiResolver resolver) {
        return MarkdownTheme.builder(DefaultMarkdownTheme.light()).emojiResolver(resolver).build();
    }

    private static EmojiResolver resolver(Map<String, byte[]> set) {
        return shortcode -> Optional.ofNullable(set.get(shortcode));
    }

    private static MarkdownComposer composer(Map<String, byte[]> set, boolean strict) {
        return MarkdownComposer.builder().theme(theme(resolver(set))).strictMode(strict).build();
    }

    private static List<UnavailableImage> unavailable(MarkdownComposer.Rendered rendered) {
        return rendered.diagnostics().stream()
                .filter(UnavailableImage.class::isInstance).map(UnavailableImage.class::cast).toList();
    }

    private static final String PLACES = """
            # Title :brokenpng:

            Text :brokenpng: and :cutpng: here.

            | Emoji | Note |
            |-------|------|
            | :emptypng: | x |
            """;

    @Test
    void anEmojiWhoseBytesCannotBeShownIsReportedByItsShortcodeWithItsLine() {
        MarkdownComposer.Rendered rendered = composer(SET, false).render(PLACES);

        assertThat(unavailable(rendered)).containsExactly(
                new UnavailableImage("brokenpng", ":brokenpng:", OptionalInt.of(1)),
                new UnavailableImage("brokenpng", ":brokenpng:", OptionalInt.of(3)),
                new UnavailableImage("cutpng", ":cutpng:", OptionalInt.of(3)),
                new UnavailableImage("emptypng", ":emptypng:", OptionalInt.of(7)));
        assertThat(unavailable(rendered).get(0).message())
                .isEqualTo("line 1: emoji image not shown: brokenpng (shown as the emoji or as :brokenpng: text)");
    }

    @Test
    void everyOutputShowsTheShortcodeTextAndNoneFails() {
        MarkdownComposer.Rendered rendered = composer(SET, false).render(PLACES);

        byte[] pdf = rendered.toPdfBytes();
        assertThat(pdfImageCount(pdf)).isZero();
        assertThat(pdfText(pdf)).contains("Title :brokenpng:", "Text :brokenpng: and :cutpng: here.", ":emptypng:");
        byte[] docx = rendered.toDocxBytes();
        assertThat(docxDrawings(docx)).isZero();
        assertThat(docxText(docx)).contains("Title :brokenpng:", "Text :brokenpng: and :cutpng: here.", ":emptypng:");
        assertThat(rendered.toImages(36)).hasSize(1);
    }

    @Test
    void theFallbackIsExactlyWhatAnEmojiTheResolverLacksGets() {
        // Damaged bytes for :rocket: give the same document as no bytes for it: the emoji set's
        // glyph here, where graph-compose-emoji is on the classpath.
        String markdown = "Launch :rocket: and :brokenpng: now\n";
        Map<String, byte[]> damaged = Map.of("rocket", CORRUPT, "brokenpng", CUT_SHORT);
        MarkdownComposer.Rendered bad = composer(damaged, false).render(markdown);
        MarkdownComposer.Rendered lacking = composer(Map.of(), false).render(markdown);

        assertThat(unavailable(bad)).extracting(UnavailableImage::source).containsExactly("rocket", "brokenpng");
        assertThat(pdfText(bad.toPdfBytes())).isEqualTo(pdfText(lacking.toPdfBytes()))
                .contains("🚀", ":brokenpng:");
        assertThat(documentXml(bad.toDocxBytes())).isEqualTo(documentXml(lacking.toDocxBytes()));
    }

    @Test
    void strictModeRefusesAnEmojiWhoseBytesCannotBeShown() {
        MarkdownComposer strict = composer(SET, true);

        assertThatThrownBy(() -> strict.render(PLACES))
                .isInstanceOf(MarkdownDiagnosticsException.class)
                .satisfies(e -> assertThat(((MarkdownDiagnosticsException) e).diagnostics()).containsExactly(
                        new UnavailableImage("brokenpng", ":brokenpng:", OptionalInt.of(1)),
                        new UnavailableImage("brokenpng", ":brokenpng:", OptionalInt.of(3)),
                        new UnavailableImage("cutpng", ":cutpng:", OptionalInt.of(3)),
                        new UnavailableImage("emptypng", ":emptypng:", OptionalInt.of(7))));
        assertThatThrownBy(() -> strict.render("Only :emptypng: here\n"))
                .isInstanceOf(MarkdownDiagnosticsException.class);
    }

    @Test
    void anExceptionTheResolverThrowsComesFromRender() {
        MarkdownComposer throwing = MarkdownComposer.create(theme(s -> {
            throw new IllegalStateException("emoji set offline");
        }));

        assertThatThrownBy(() -> throwing.render("Hi :rocket:\n"))
                .isExactlyInstanceOf(IllegalStateException.class)
                .hasMessage("emoji set offline");
    }

    @Test
    void anEmojiTheResolverLacksIsNotReported() {
        MarkdownComposer.Rendered rendered = composer(SET, true).render("A :nosuchpng: and :rocket: here\n");

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).contains(":nosuchpng:", "🚀");
    }

    @Test
    void aDrawableEmojiIsNotReportedAndIsDrawnInEveryOutput() {
        MarkdownComposer.Rendered rendered = composer(SET, true)
                .render("# Go :goodpng:\n\nText :goodpng: here.\n\n| A |\n|---|\n| :goodpng: |\n");

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).doesNotContain(":goodpng:");
        assertThat(docxDrawings(rendered.toDocxBytes())).isEqualTo(3);
    }

    @Test
    void eachShortcodeIsResolvedOnceForTheRenderAndEveryOutput() {
        Map<String, Integer> calls = new HashMap<>();
        EmojiResolver counting = shortcode -> {
            calls.merge(shortcode, 1, Integer::sum);
            return Optional.ofNullable(SET.get(shortcode));
        };
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme(counting))
                .render(":goodpng: :goodpng: :brokenpng: :brokenpng: :nosuchpng:\n");
        rendered.toPdfBytes();
        rendered.toDocxBytes();

        assertThat(calls).containsOnly(Map.entry("goodpng", 1), Map.entry("brokenpng", 1), Map.entry("nosuchpng", 1));
    }

    @Test
    void aResolverThatReusesItsArrayCannotChangeWhatWasChecked() {
        byte[] shared = PNG.clone();
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme(s -> Optional.of(shared)))
                .render("A :goodpng: here\n");
        Arrays.fill(shared, (byte) 0);

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(pdfImageCount(rendered.toPdfBytes())).isEqualTo(1);
    }

    @Test
    void aModelWithoutSourceReportsWithoutALine() {
        MarkdownDocument model = new MarkdownDocument(List.of(new ParagraphNode(
                List.of(new TextRun("Hi "), new EmojiRun("brokenpng")))));

        MarkdownComposer.Rendered rendered = composer(SET, false).render(model);

        assertThat(unavailable(rendered)).containsExactly(
                new UnavailableImage("brokenpng", ":brokenpng:", OptionalInt.empty()));
    }

    @Test
    void imagesAndEmojiAreReportedTogetherInDocumentOrder() {
        String markdown = "Before :brokenpng:\n\n![Lost](missing.png)\n\nAfter :cutpng:\n";

        MarkdownComposer.Rendered rendered = composer(SET, false).render(markdown);

        assertThat(unavailable(rendered)).extracting(UnavailableImage::source, UnavailableImage::line)
                .containsExactly(
                        tuple("brokenpng", OptionalInt.of(1)),
                        tuple("missing.png", OptionalInt.of(3)),
                        tuple("cutpng", OptionalInt.of(5)));
    }

    @Test
    void anImageAddressThatReadsLikeAShortcodeDoesNotGiveTheEmojiItsLine() {
        MarkdownComposer.Rendered rendered = composer(SET, false).render("![pic](brokenpng)\n\nThen :brokenpng:\n");

        assertThat(unavailable(rendered)).containsExactly(
                new UnavailableImage("brokenpng", "pic", OptionalInt.of(1)),
                new UnavailableImage("brokenpng", ":brokenpng:", OptionalInt.of(3)));
    }

    @Test
    void anEmojiInLinkTextInAListAndInAFootnoteIsReportedWithItsLine() {
        String markdown = """
                See [go :brokenpng:](https://example.com) now.

                - item :cutpng:

                Note[^1] and ![alt :brokenpng:](missing.png).

                [^1]: Foot :emptypng:
                """;

        MarkdownComposer.Rendered rendered = composer(SET, false).render(markdown);

        // The emoji inside an image's alt text is text of the alt, not an emoji of the document.
        assertThat(unavailable(rendered)).extracting(UnavailableImage::source, UnavailableImage::line)
                .containsExactly(
                        tuple("brokenpng", OptionalInt.of(1)),
                        tuple("cutpng", OptionalInt.of(3)),
                        tuple("missing.png", OptionalInt.of(5)),
                        tuple("emptypng", OptionalInt.of(7)));
        assertThat(pdfText(rendered.toPdfBytes())).contains("go :brokenpng:", ":cutpng:", ":emptypng:");
    }

    @Test
    void anEmojiACustomRendererBuildsIsResolvedWhenTheOutputIsBuiltAndNotChecked() {
        // The document holds no :brokenpng:, so render(...) never sees it: the custom renderer's
        // own EmojiRun is resolved through the theme's resolver as the output is built.
        MarkdownTheme custom = MarkdownTheme.builder(theme(resolver(SET)))
                .customBlock("badge", (node, host, ctx) -> host.addRich(ctx.toRich(
                        List.of(new EmojiRun("brokenpng")), ctx.paragraphInline())))
                .build();

        // Alone, and beside an emoji of the document, which render(...) does check.
        for (String markdown : List.of(":::badge\nx\n:::\n", ":::badge\nx\n:::\n\nA :goodpng: here\n")) {
            MarkdownComposer.Rendered rendered = MarkdownComposer.create(custom).render(markdown);

            assertThat(rendered.diagnostics()).isEmpty();
            assertThatThrownBy(rendered::toPdfBytes).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(rendered::toDocxBytes).isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void aClasspathEmojiSetWithADamagedAndAnEmptyFileIsReportedAndRenders(@TempDir Path folder) throws IOException {
        Path set = Files.createDirectories(folder.resolve("badset"));
        Files.write(set.resolve("brokenpng.png"), CORRUPT);
        Files.write(set.resolve("emptypng.png"), EMPTY);
        Files.write(set.resolve("goodpng.png"), PNG);
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        try (URLClassLoader loader = new URLClassLoader(new URL[] {folder.toUri().toURL()}, null)) {
            thread.setContextClassLoader(loader);
            MarkdownTheme classpath = theme(new ClasspathEmojiResolver("badset"));

            MarkdownComposer.Rendered rendered = MarkdownComposer.create(classpath)
                    .render("A :brokenpng:, :emptypng: and :goodpng: here\n");

            assertThat(unavailable(rendered)).containsExactly(
                    new UnavailableImage("brokenpng", ":brokenpng:", OptionalInt.of(1)),
                    new UnavailableImage("emptypng", ":emptypng:", OptionalInt.of(1)));
            byte[] pdf = rendered.toPdfBytes();
            assertThat(pdfImageCount(pdf)).isEqualTo(1);
            assertThat(pdfText(pdf)).contains(":brokenpng:", ":emptypng:").doesNotContain(":goodpng:");
            assertThat(docxDrawings(rendered.toDocxBytes())).isEqualTo(1);
            assertThatThrownBy(() -> MarkdownComposer.builder().theme(classpath).strictMode(true).build()
                    .render("A :brokenpng: here\n"))
                    .isInstanceOf(MarkdownDiagnosticsException.class);
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    // ---- read-back helpers ----

    private static byte[] png() {
        BufferedImage image = new BufferedImage(8, 8, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                image.setRGB(x, y, 0xFFFF8800);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            ImageIO.write(image, "png", out);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out.toByteArray();
    }

    private static String pdfText(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static int pdfImageCount(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            int count = 0;
            for (PDPage page : document.getPages()) {
                PDResources resources = page.getResources();
                for (COSName name : resources.getXObjectNames()) {
                    if (resources.getXObject(name) instanceof PDImageXObject) {
                        count++;
                    }
                }
            }
            return count;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String documentXml(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        throw new AssertionError("no word/document.xml");
    }

    private static int docxDrawings(byte[] docx) {
        Matcher m = Pattern.compile("<w:drawing>").matcher(documentXml(docx));
        int count = 0;
        while (m.find()) {
            count++;
        }
        return count;
    }

    /** The text of each paragraph, one per line. */
    private static String docxText(byte[] docx) {
        List<String> paragraphs = new ArrayList<>();
        Matcher p = Pattern.compile("<w:p[ >].*?</w:p>", Pattern.DOTALL).matcher(documentXml(docx));
        Pattern t = Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>");
        while (p.find()) {
            StringBuilder text = new StringBuilder();
            Matcher m = t.matcher(p.group());
            while (m.find()) {
                text.append(m.group(1));
            }
            paragraphs.add(text.toString());
        }
        return String.join("\n", paragraphs);
    }
}
