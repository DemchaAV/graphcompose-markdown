package io.github.demchaav.markdown.fonts;

import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.AcademicTheme;
import io.github.demchaav.markdown.theme.packs.BusinessReportTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import io.github.demchaav.markdown.theme.packs.GitHubTheme;
import io.github.demchaav.markdown.theme.packs.MinimalTheme;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;
import io.github.demchaav.markdown.theme.tokens.TypographyTokens;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With {@code graph-compose-fonts} on the classpath, a PDF set in Helvetica, Times or Courier
 * draws a character those fonts lack in a bundled font: Fira Sans, Tinos or Cousine, then Amiri
 * for Arabic. Text the built-in fonts draw, the DOCX and the output without the artifact stay as
 * they were; what no font has is still reported.
 *
 * <p>Glyphs are read back from the PDF's drawing commands, so a character drawn as {@code ?} or
 * as a font's empty glyph counts as not drawn. "As they were" is measured against the same
 * document rendered in a class loader that hides the font artifact, where nothing can fall back,
 * byte for byte apart from what changes on every write: the PDF's file identifier, and the DOCX's
 * creation time.</p>
 */
class BuiltInFontFallbackTest {

    /**
     * Cyrillic, Greek, Arabic and symbols in a heading, body text, bold, italic, inline code, a
     * code block and a table, then Japanese, which no bundled font has. Each letter the checks
     * name appears in one place only: 'З' the heading, 'Т' the body, 'ж' bold, 'у' italic, 'д'
     * inline code, 'ш' the code block, 'К' the header cell, 'я' a body cell.
     */
    static final String MIXED = """
            # Заголовок Ωmega ≤

            Текст Ελληνικά ≥ ≠ → ← ₴, **жирный Ωμέγα**, *курсив λέξη*, `код κώδικας ≠`, عربي.

            | Колонка | Στήλη |
            |---|---|
            | ячейка ≤ | ok |

            ```
            шрифт κώδικα → ₴
            ```

            日本語
            """;

    /** Latin text in every place a theme styles: nothing in it needs a fallback font. */
    static final String LATIN = """
            # Title

            Plain **bold** *italic* ***both*** `code` text, with a [link](https://example.com), "quotes" and € 5.

            | a | b |
            |---|---|
            | one | **two** |

            ```java
            int x = 1; // comment
            ```

            - item one
            - item two

            > A quote.
            """;

    private static final Set<Integer> JAPANESE = Set.of(0x65E5, 0x672C, 0x8A9E);

    /** Every ready theme whose fonts are Helvetica, Times and Courier, by a name the probe knows. */
    static List<String> builtInFontThemes() {
        return List.of("default-light", "default-dark", "github-light", "github-dark", "minimal", "academic",
                "business-report");
    }

    static MarkdownTheme theme(String name) {
        return switch (name) {
            case "default-light" -> DefaultMarkdownTheme.light();
            case "default-dark" -> DefaultMarkdownTheme.dark();
            case "github-light" -> GitHubTheme.light();
            case "github-dark" -> GitHubTheme.dark();
            case "minimal" -> MinimalTheme.light();
            case "academic" -> AcademicTheme.light();
            case "business-report" -> BusinessReportTheme.light();
            case "embedded-fonts" -> EmbeddedFontsTheme.light();
            default -> throw new IllegalArgumentException(name);
        };
    }

    // ------------------------------------------------------------------ drawn

    @ParameterizedTest
    @MethodSource("builtInFontThemes")
    void drawsWhatTheBuiltInFontsLackInABundledFontAndReportsOnlyJapanese(String name) throws IOException {
        MarkdownTheme theme = theme(name);
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render(MIXED);

        assertThat(missing(rendered.diagnostics())).as("the characters still reported").isEqualTo(JAPANESE);

        List<Glyph> glyphs = glyphs(rendered.toPdfBytes());
        Set<Integer> drawn = glyphs.stream().filter(Glyph::drawn)
                .flatMap(g -> g.text().codePoints().boxed()).collect(Collectors.toCollection(TreeSet::new));
        Set<Integer> expected = MIXED.codePoints().filter(c -> c > 0x7F && !JAPANESE.contains(c))
                .boxed().collect(Collectors.toCollection(TreeSet::new));
        assertThat(drawn).as("every Cyrillic, Greek and Arabic letter and symbol is drawn").containsAll(expected);
        assertThat(glyphs).filteredOn(g -> g.text().equals("?")).as("a '?' for each Japanese character").hasSize(3);

        TypographyTokens typography = theme.tokens().typography();
        String body = fallback(typography.bodyFamily());
        String heading = fallback(typography.headingFamily());
        assertThat(fontOf(glyphs, "Т")).as("body text").contains(body + "-Regular");
        assertThat(fontOf(glyphs, "ж")).as("bold").contains(body + "-Bold");
        assertThat(fontOf(glyphs, "у")).as("italic").contains(body + "-Italic");
        assertThat(fontOf(glyphs, "я")).as("a body cell").contains(body + "-Regular");
        assertThat(fontOf(glyphs, "К")).as("a header cell").contains(body + "-");
        assertThat(fontOf(glyphs, "З")).as("the heading").contains(heading + "-");
        assertThat(fontOf(glyphs, "д")).as("inline code").contains("Cousine-Regular");
        assertThat(fontOf(glyphs, "ш")).as("a code block").contains("Cousine-Regular");
        assertThat(fontOf(glyphs, "ع")).as("Arabic").contains("Amiri-Regular");
        assertThat(fontOf(glyphs, "e")).as("Latin stays in the built-in font").doesNotContain("+");
    }

    /** The bundled family a built-in token family falls back to, as its PDF font names start. */
    private static String fallback(FontFamily family) {
        return switch (family) {
            case SANS -> "FiraSans";
            case SERIF -> "Tinos";
            case MONO -> "Cousine";
            default -> throw new IllegalArgumentException("not a built-in family: " + family);
        };
    }

    @Test
    void aThemeThatRegistersAHelveticaFamilyItselfKeepsIt() throws IOException {
        FontFamilyDefinition own = standard(FontName.HELVETICA).withFallbacks(List.of(FontName.PT_SANS));
        MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light()).fontFamily(own).build();
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render("Текст عربي `код`\n");

        List<Glyph> glyphs = glyphs(rendered.toPdfBytes());
        assertThat(fontOf(glyphs, "Т")).as("the theme's own fallback").contains("PTSans");
        assertThat(missing(rendered.diagnostics())).as("PT Sans has no Arabic, and the theme's chain has no Amiri")
                .containsExactlyInAnyOrder(0x639, 0x631, 0x628, 0x64A);
        assertThat(fontOf(glyphs, "д")).as("Courier, which the theme does not register, still falls back")
                .contains("Cousine-Regular");
    }

    @Test
    void footerTextIsDrawnWithoutTheFallbackAndReported() throws IOException {
        MarkdownTheme light = DefaultMarkdownTheme.light();
        MarkdownTheme theme = MarkdownTheme.builder(light).tokens(light.tokens().withFooter(new FooterTokens(
                true, "Жук", "", "", 9.0, DocumentColor.rgb(120, 120, 120), true))).build();
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render("Жук\n");

        List<Glyph> glyphs = glyphs(rendered.toPdfBytes());
        assertThat(glyphs).filteredOn(g -> g.text().equals("Ж")).as("the body's Ж").hasSize(1);
        assertThat(glyphs).filteredOn(g -> g.text().equals("?")).as("the footer's Жук").hasSize(3);
        assertThat(rendered.diagnostics()).containsExactly(
                new MissingGlyph('Ж', "Helvetica", 1, "Жук"),
                new MissingGlyph('у', "Helvetica", 1, "Жук"),
                new MissingGlyph('к', "Helvetica", 1, "Жук"));
    }

    @Test
    void aTableColumnIsWideEnoughForItsWidestCyrillicWord() throws IOException {
        String word = "Шшшшшшшшшшшшшшшш";
        String latin = "filler ".repeat(40).trim();
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render("| A | B |\n|---|---|\n| " + word + " | " + latin + " |\n");

        List<Glyph> glyphs = glyphs(rendered.toPdfBytes());
        List<Glyph> letters = glyphs.stream().filter(g -> g.text().equals("ш") || g.text().equals("Ш")).toList();
        assertThat(letters).as("the word's letters").hasSize(word.length());
        assertThat(letters).extracting(Glyph::baseline).as("the word is drawn on one line").containsOnly(
                letters.get(0).baseline());
        double wordEnd = letters.get(letters.size() - 1).x() + letters.get(letters.size() - 1).width();
        double columnB = glyphs.stream().filter(g -> g.text().equals("f")).mapToDouble(Glyph::x).min().orElseThrow();
        assertThat(wordEnd).as("the word ends before the next column's text starts").isLessThan(columnB);
    }

    // ------------------------------------------------------------------ unchanged

    @ParameterizedTest
    @MethodSource("builtInFontThemes")
    void latinTextIsWrittenByteForByteAsWithoutTheFontArtifact(String name) throws Exception {
        byte[] pdf = MarkdownComposer.create(theme(name)).render(LATIN).toPdfBytes();

        try (URLClassLoader hidden = withoutFontArtifact()) {
            assertThat(pdf(pdf)).as("the PDF of %s", name).isEqualTo(pdf((byte[]) call(hidden, "pdf", name, LATIN)));
        }
        try (PDDocument document = Loader.loadPDF(pdf)) {
            Set<String> fonts = new TreeSet<>();
            for (PDPage page : document.getPages()) {
                for (var font : page.getResources().getFontNames()) {
                    fonts.add(page.getResources().getFont(font).getName());
                }
            }
            assertThat(fonts).as("no bundled font is embedded when no character needs one")
                    .allSatisfy(font -> assertThat(font).doesNotContain("+"));
        }
    }

    @Test
    void theDocxIsWrittenByteForByteAsWithoutTheFontArtifact() throws Exception {
        byte[] benchmark = MarkdownComposer.create(MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .imageResolver(Probe.benchmarkImages()).build()).render(Probe.benchmark()).toDocxBytes();
        byte[] mixed = MarkdownComposer.create(DefaultMarkdownTheme.light()).render(MIXED).toDocxBytes();

        try (URLClassLoader hidden = withoutFontArtifact()) {
            assertThat(docx(benchmark)).as("the benchmark's DOCX").isEqualTo(docx((byte[]) call(hidden, "benchmarkDocx")));
            assertThat(docx(mixed)).as("the mixed document's DOCX")
                    .isEqualTo(docx((byte[]) call(hidden, "docx", "default-light", MIXED)));
        }
        assertThat(fontParts(mixed)).as("no font is embedded in the DOCX").isEmpty();
    }

    @Test
    void theEmbeddedFontsThemeIsWrittenAsWithoutTheFallback() throws IOException {
        MarkdownTheme embedded = EmbeddedFontsTheme.light();
        // registering the standard families as they are leaves no name for the fallback to take
        MarkdownTheme without = MarkdownTheme.builder(embedded).fontFamilies(DefaultFonts.standardFamilies()).build();

        MarkdownComposer.Rendered rendered = MarkdownComposer.create(embedded).render(MIXED);
        MarkdownComposer.Rendered reference = MarkdownComposer.create(without).render(MIXED);
        assertThat(pdf(rendered.toPdfBytes())).isEqualTo(pdf(reference.toPdfBytes()));
        assertThat(docx(rendered.toDocxBytes())).isEqualTo(docx(reference.toDocxBytes()));
        assertThat(rendered.diagnostics()).isEqualTo(reference.diagnostics());
    }

    // ------------------------------------------------------------------ probe in the hidden loader

    /** Runs inside a class loader without the font artifact. */
    public static final class Probe {
        private Probe() {
        }

        /** @return the PDF of {@code markdown} in the named theme */
        public static byte[] pdf(String theme, String markdown) {
            return MarkdownComposer.create(theme(theme)).render(markdown).toPdfBytes();
        }

        /** @return the DOCX of {@code markdown} in the named theme */
        public static byte[] docx(String theme, String markdown) {
            return MarkdownComposer.create(theme(theme)).render(markdown).toDocxBytes();
        }

        /** @return the benchmark's DOCX in the default theme, its two images from local files */
        public static byte[] benchmarkDocx() {
            return MarkdownComposer.create(MarkdownTheme.builder(DefaultMarkdownTheme.light())
                    .imageResolver(benchmarkImages()).build()).render(benchmark()).toDocxBytes();
        }

        static String benchmark() {
            return new String(resource("rendering-benchmark.md"), StandardCharsets.UTF_8);
        }

        static ImageResolver benchmarkImages() {
            byte[] landscape = resource("images/landscape.png");
            byte[] square = resource("images/square.png");
            return address -> address.startsWith("https://images.unsplash.com/") ? Optional.of(landscape)
                    : address.startsWith("https://github.githubassets.com/") ? Optional.of(square)
                    : Optional.empty();
        }

        private static byte[] resource(String name) {
            try (InputStream in = Probe.class.getResourceAsStream("/markdown/benchmark/" + name)) {
                if (in == null) {
                    throw new IllegalStateException("missing test resource " + name);
                }
                return in.readAllBytes();
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** This test's class path without the font artifact, loading every class itself. */
    private static URLClassLoader withoutFontArtifact() throws IOException {
        List<URL> urls = new ArrayList<>();
        boolean hidden = false;
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (entry.isBlank()) {
                continue;
            }
            if (Paths.get(entry).getFileName().toString().startsWith("graph-compose-fonts")) {
                hidden = true;
            } else {
                urls.add(Paths.get(entry).toUri().toURL());
            }
        }
        assertThat(hidden).as("the class path lists the font artifact").isTrue();
        URLClassLoader loader = new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
        assertThat(loader.getResource("fonts/google/firasans/FiraSans-Regular.ttf")).as("the fonts are hidden").isNull();
        return loader;
    }

    /** Calls a public static method of {@link Probe} in {@code loader}, rethrowing what it throws. */
    private static Object call(ClassLoader loader, String method, Object... args) throws Exception {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try {
            Class<?> probe = Class.forName(Probe.class.getName(), true, loader);
            Class<?>[] types = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) {
                types[i] = args[i].getClass();
            }
            return probe.getMethod(method, types).invoke(null, args);
        } catch (InvocationTargetException thrown) {
            if (thrown.getCause() instanceof Exception exception) {
                throw exception;
            }
            throw thrown;
        } finally {
            thread.setContextClassLoader(previous);
        }
    }

    // ------------------------------------------------------------------ helpers

    private static FontFamilyDefinition standard(FontName font) {
        return DefaultFonts.standardFamilies().stream().filter(d -> d.name().sameFamily(font)).findFirst()
                .orElseThrow();
    }

    private static Set<Integer> missing(List<MarkdownDiagnostic> diagnostics) {
        return diagnostics.stream().filter(MissingGlyph.class::isInstance)
                .map(d -> ((MissingGlyph) d).codePoint()).collect(Collectors.toCollection(TreeSet::new));
    }

    /**
     * A PDF's bytes as text (ISO-8859-1, one character per byte) without its file identifier,
     * which PDFBox makes new on every write.
     */
    private static String pdf(byte[] pdf) {
        return FILE_ID.matcher(new String(pdf, StandardCharsets.ISO_8859_1)).replaceAll("/ID []");
    }

    private static final Pattern FILE_ID = Pattern.compile("/ID \\[<[0-9A-F]+>\\s*<[0-9A-F]+>]");

    /**
     * A DOCX's parts in order, each as its name and its bytes as text (ISO-8859-1), without the
     * creation time, which POI writes in {@code docProps/core.xml} and in each zip entry.
     */
    private static List<String> docx(byte[] docx) throws IOException {
        List<String> parts = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                String content = new String(zip.readAllBytes(), StandardCharsets.ISO_8859_1);
                parts.add(entry.getName() + "\n" + CREATED.matcher(content).replaceAll("$1$2"));
            }
        }
        return parts;
    }

    private static final Pattern CREATED = Pattern.compile("(<dcterms:created[^>]*>)[^<]*(</dcterms:created>)");

    private static List<String> fontParts(byte[] docx) throws IOException {
        List<String> parts = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().startsWith("word/fonts/")) {
                    parts.add(entry.getName());
                }
            }
        }
        return parts;
    }

    /** The PDF font that draws the first painted {@code text}. */
    private static String fontOf(List<Glyph> glyphs, String text) {
        return glyphs.stream().filter(g -> g.text().equals(text)).map(Glyph::font).findFirst()
                .orElseThrow(() -> new AssertionError("'" + text + "' is not drawn"));
    }

    /** One painted character: its text, the font's base name, and whether the font drew it. */
    private record Glyph(String text, String font, double x, double baseline, double width, boolean noGlyph) {
        boolean drawn() {
            return !noGlyph && !text.equals("?");
        }
    }

    /** Reads every painted glyph; invisible text (rendering mode 3 or 7) paints nothing. */
    private static List<Glyph> glyphs(byte[] pdf) throws IOException {
        List<Glyph> glyphs = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper reader = new PDFTextStripper() {
                @Override
                protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement)
                        throws IOException {
                    RenderingMode mode = getGraphicsState().getTextState().getRenderingMode();
                    if (mode.isFill() || mode.isStroke()) {
                        String text = font.toUnicode(code);
                        boolean noGlyph = text == null
                                || font instanceof PDType0Font type0 && type0.codeToGID(code) == 0;
                        glyphs.add(new Glyph(text == null ? "\uFFFD" : text, font.getName(),
                                matrix.getTranslateX(), matrix.getTranslateY(),
                                displacement.getX() * matrix.getScalingFactorX(), noGlyph));
                    }
                    super.showGlyph(matrix, font, code, displacement);
                }
            };
            reader.writeText(document, new StringWriter());
        }
        return glyphs;
    }
}
