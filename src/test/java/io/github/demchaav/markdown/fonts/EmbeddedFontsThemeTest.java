package io.github.demchaav.markdown.fonts;

import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.TypographyTokens;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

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
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The ready theme with embedded fonts draws the benchmark's Cyrillic and symbols in PDF and
 * DOCX, and refuses to build when the font artifact is missing.
 *
 * <p>The benchmark is rendered unchanged. Its glyphs are read back from the PDF's drawing
 * commands, so a character replaced by {@code ?} or drawn as the font's empty glyph counts as
 * not drawn.</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class EmbeddedFontsThemeTest {

    private static final String BENCHMARK_SHA256 =
            "f5440607cee15639d509e4a32d80b4fbd46cb30a576c02df7e5c877a49947cd3";
    private static final String LANDSCAPE_URL =
            "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=800&q=80";
    private static final String SQUARE_URL =
            "https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png";

    /** The benchmark's Cyrillic lines and its symbols that the base-14 fonts cannot draw. */
    private static final String CYRILLIC = "Українська: Генерація документів та форматування тексту."
            + "Русский: Создание и редактирование документов.";
    private static final String SYMBOLS = "₴≤≥≠→←";
    /** The benchmark's Arabic line, without its full stop. */
    private static final String ARABIC = "إنشاء المستندات وتنسيق النصوص";

    /** A4 with the default theme's 56 pt margins; the content box's right edge. */
    private static final double LEFT_EDGE = 56.0;
    private static final double RIGHT_EDGE = 595.2755905511811 - 56.0;

    private String benchmark;
    private final Map<String, Rendered> renders = new HashMap<>();

    @BeforeAll
    void readBenchmark() throws Exception {
        byte[] bytes = resource("rendering-benchmark.md");
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))
                .as("the benchmark is used unchanged")
                .isEqualTo(BENCHMARK_SHA256);
        benchmark = new String(bytes, StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ PDF

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void reportsOnlyJapaneseAsMissing(String variant) throws Exception {
        Set<Integer> missing = new TreeSet<>();
        for (MarkdownDiagnostic diagnostic : render(variant).diagnostics) {
            if (diagnostic instanceof MissingGlyph glyph) {
                missing.add(glyph.codePoint());
            }
        }
        assertThat(missing).as("Japanese is still reported, not lost silently")
                .anyMatch(EmbeddedFontsThemeTest::japanese);
        assertThat(missing).as("only Japanese is missing; Arabic is drawn in Amiri")
                .allMatch(EmbeddedFontsThemeTest::japanese);
        assertThat(missing).as("no Cyrillic letter or symbol is missing")
                .doesNotContainAnyElementsOf(expected());
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void drawsCyrillicAndSymbolsInFiraSans(String variant) throws Exception {
        List<Glyph> glyphs = render(variant).glyphs;
        Set<Integer> drawn = new TreeSet<>();
        Set<Integer> amiri = new TreeSet<>();
        for (Glyph glyph : glyphs) {
            if (glyph.drawn() && glyph.font().contains("FiraSans")) {
                glyph.text().codePoints().forEach(drawn::add);
            }
            if (glyph.drawn() && glyph.font().contains("Amiri-")) {
                glyph.text().codePoints().forEach(amiri::add);
            }
        }
        assertThat(drawn).as("Cyrillic and symbols drawn in Fira Sans").containsAll(expected());
        assertThat(amiri).as("the benchmark's Arabic letters drawn in Amiri")
                .containsAll(ARABIC.codePoints().filter(c -> c != ' ').boxed().toList());
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void drawsTextInFiraSansAndCodeInJetBrainsMono(String variant) throws Exception {
        // spaces too: the space after an alert's icon used to fall back to the engine's Helvetica
        Set<String> faces = render(variant).glyphs.stream()
                .filter(Glyph::drawn)
                .map(glyph -> glyph.font().substring(glyph.font().indexOf('+') + 1))
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(faces).contains("FiraSans-Regular", "FiraSans-Bold", "FiraSans-Italic", "FiraSans-BoldItalic",
                "JetBrainsMono-Regular", "Amiri-Regular");
        assertThat(faces).as("no text, not even a space, falls back to a base-14 font")
                .allMatch(face -> face.startsWith("FiraSans-") || face.startsWith("JetBrainsMono-")
                        || face.startsWith("Amiri-"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void keepsEveryGlyphInsideTheContentBox(String variant) throws Exception {
        List<Glyph> outside = render(variant).glyphs.stream()
                .filter(Glyph::drawn)
                .filter(glyph -> glyph.x() < LEFT_EDGE - 0.5 || glyph.x() + glyph.width() > RIGHT_EDGE + 0.5)
                .toList();
        assertThat(outside).as("glyphs past the content box").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void keepsCodeLinesApartByTheFontsLineHeight(String variant) throws Exception {
        // the code lines of each page, by baseline, from the top
        Map<Integer, TreeSet<Double>> baselines = new HashMap<>();
        for (Glyph glyph : render(variant).glyphs) {
            if (glyph.drawn() && glyph.font().contains("JetBrainsMono")) {
                baselines.computeIfAbsent(glyph.page(), page -> new TreeSet<>()).add(round(glyph.baseline()));
            }
        }
        assertThat(baselines).isNotEmpty();
        double size = DefaultMarkdownTheme.light().tokens().typography().codeSize();
        for (TreeSet<Double> page : baselines.values()) {
            Double previous = null;
            for (double baseline : page) {
                if (previous != null) {
                    // JetBrains Mono's ascent and descent take 1.32 of its size
                    assertThat(baseline - previous).as("code line pitch").isGreaterThanOrEqualTo(1.32 * size - 0.05);
                }
                previous = baseline;
            }
        }
    }

    // ------------------------------------------------------------------ DOCX

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void namesAndEmbedsTheFontsInDocx(String variant) throws Exception {
        Map<String, byte[]> parts = render(variant).docx;
        String document = new String(parts.get("word/document.xml"), StandardCharsets.UTF_8);
        String styles = new String(parts.get("word/styles.xml"), StandardCharsets.UTF_8);
        String fontTable = new String(parts.get("word/fontTable.xml"), StandardCharsets.UTF_8);
        assertThat(styles).as("text without its own font is in Fira Sans")
                .containsPattern("<w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Fira Sans\"");
        // the fonts the runs name, a run that only breaks a line or holds a space included
        Set<String> named = new TreeSet<>();
        Matcher runs = Pattern.compile("<w:r(?:\\s[^>]*)?>(.*?)</w:r>").matcher(document);
        Pattern font = Pattern.compile("<w:rFonts w:ascii=\"([^\"]+)\"");
        while (runs.find()) {
            Matcher named1 = font.matcher(runs.group(1));
            if (named1.find()) {
                named.add(named1.group(1));
            }
        }
        // the Arabic line's words are runs in Amiri, the fallback of the text font
        assertThat(named).containsExactly("Amiri", "JetBrains Mono");
        for (String family : List.of("Fira Sans", "JetBrains Mono", "Amiri")) {
            assertThat(fontTable).as(family + " embedded")
                    .containsPattern("<w:font w:name=\"" + family + "\"><w:embedRegular ");
        }
        assertThat(parts.keySet()).anyMatch(name -> name.startsWith("word/fonts/"));
        assertThat(document).contains("Українська", "Русский", "₴500", "≤ ≥ ≠ → ←");
    }

    // ------------------------------------------------------------------ Lato

    @Test
    void drawsCyrillicAndSymbolsInLato() throws Exception {
        MarkdownTheme base = DefaultMarkdownTheme.light();
        MarkdownTheme lato = MarkdownTheme.builder(base).tokens(base.tokens().withTypography(
                base.tokens().typography().withBodyFamily(FontFamily.LATO).withHeadingFamily(FontFamily.LATO)))
                .build();
        String text = "Привіт, **світ** *ї* ₴500 ≤ ≥ ≠ → ←";
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(lato).render("# Заголовок\n\n" + text + "\n");

        assertThat(rendered.diagnostics()).as("nothing is missing").isEmpty();
        Set<String> faces = new TreeSet<>();
        Set<Integer> drawn = new TreeSet<>();
        for (Glyph glyph : glyphs(rendered.toPdfBytes())) {
            if (glyph.drawn() && !glyph.text().isBlank()) {
                faces.add(glyph.font().substring(glyph.font().indexOf('+') + 1));
                glyph.text().codePoints().forEach(drawn::add);
            }
        }
        assertThat(faces).containsExactlyInAnyOrder("Lato-Regular", "Lato-Bold", "Lato-Italic");
        assertThat(drawn).containsAll(("Заголовок" + text).codePoints().filter(c -> c > 0x7F).boxed().toList());

        Map<String, byte[]> parts = unzip(rendered.toDocxBytes());
        assertThat(new String(parts.get("word/styles.xml"), StandardCharsets.UTF_8))
                .contains("<w:rFonts w:ascii=\"Lato\"");
        assertThat(new String(parts.get("word/fontTable.xml"), StandardCharsets.UTF_8))
                .contains("<w:font w:name=\"Lato\"><w:embedRegular ");
    }

    // ------------------------------------------------------------------ missing artifact

    @Test
    void refusesToBuildWithoutTheFontArtifact() throws Exception {
        try (URLClassLoader hidden = withoutFontArtifact()) {
            assertThat(hidden.getResource("fonts/google/firasans/FiraSans-Regular.ttf"))
                    .as("the font artifact is hidden").isNull();
            Class<?> ready = Class.forName(EmbeddedFontsTheme.class.getName(), true, hidden);
            assertThat(ready.getClassLoader()).isSameAs(hidden);

            for (String variant : List.of("light", "dark")) {
                assertThatThrownBy(() -> call(hidden, ready, variant))
                        .isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("io.github.demchaav:graph-compose-fonts")
                        .hasMessageContaining("FIRA_SANS");
            }
            Class<?> standard = Class.forName(DefaultMarkdownTheme.class.getName(), true, hidden);
            assertThat(call(hidden, standard, "light")).as("the default theme needs no font artifact").isNotNull();
        }
    }

    @Test
    void refusesEveryBundledFamilyWithoutTheFontArtifact() throws Exception {
        try (URLClassLoader hidden = withoutFontArtifact()) {
            Class<?> check = Class.forName(Probe.class.getName(), true, hidden);
            for (String slot : List.of("body", "heading", "code")) {
                for (FontFamily family : FontFamily.values()) {
                    Object result = call(hidden, check, "build", slot, family.name());
                    String as = family.name() + " as the " + slot + " family";
                    if (family == FontFamily.SANS || family == FontFamily.SERIF || family == FontFamily.MONO) {
                        assertThat(result).as(as).isEqualTo("built");
                    } else {
                        assertThat((String) result).as(as)
                                .startsWith("IllegalStateException")
                                .contains("io.github.demchaav:graph-compose-fonts");
                    }
                }
            }
        }
    }

    /** Runs inside the class loader without the font artifact. */
    public static final class Probe {
        private Probe() {
        }

        /**
         * Builds typography tokens with {@code family} in one slot and base-14 families in the others.
         *
         * @param slot   {@code body}, {@code heading} or {@code code}
         * @param family the family's constant name
         * @return {@code built}, or the exception's simple name and message
         */
        public static String build(String slot, String family) {
            FontFamily tried = FontFamily.valueOf(family);
            try {
                new TypographyTokens(
                        slot.equals("body") ? tried : FontFamily.SANS,
                        slot.equals("heading") ? tried : FontFamily.SANS,
                        slot.equals("code") ? tried : FontFamily.MONO,
                        11, 9.5, 1.4, List.of(26.0, 21.0, 17.0, 14.0, 12.0, 11.0));
                return "built";
            } catch (RuntimeException refused) {
                return refused.getClass().getSimpleName() + ": " + refused.getMessage();
            }
        }
    }

    // ------------------------------------------------------------------ default theme

    @Test
    void leavesTheDefaultThemeInBaseFourteenFonts() {
        for (MarkdownTheme theme : List.of(DefaultMarkdownTheme.light(), DefaultMarkdownTheme.dark())) {
            TypographyTokens typography = theme.tokens().typography();
            assertThat(List.of(typography.bodyFamily(), typography.headingFamily(), typography.codeFamily()))
                    .containsExactly(FontFamily.SANS, FontFamily.SANS, FontFamily.MONO);
            assertThat(theme.fontFamilies()).isEmpty();
        }
    }

    @Test
    void keepsTheDefaultThemesSizesSpacingAndColours() {
        assertSameButFonts(EmbeddedFontsTheme.light(), DefaultMarkdownTheme.light());
        assertSameButFonts(EmbeddedFontsTheme.dark(), DefaultMarkdownTheme.dark());
    }

    private static void assertSameButFonts(MarkdownTheme ready, MarkdownTheme base) {
        TypographyTokens fonts = base.tokens().typography()
                .withBodyFamily(FontFamily.FIRA_SANS)
                .withHeadingFamily(FontFamily.FIRA_SANS)
                .withCodeFamily(FontFamily.MONO_JETBRAINS);
        assertThat(ready.tokens())
                .usingRecursiveComparison()
                .withEqualsForType((a, b) -> a == null ? b == null : b != null && a.color().equals(b.color()),
                        DocumentColor.class)
                .isEqualTo(base.tokens().withTypography(fonts));
        // the engine registers its bundled fonts itself; the theme registers its text and code fonts
        // again only to give them Amiri as their fallback
        assertThat(ready.fontFamilies()).hasSize(2).allSatisfy(family -> {
            assertThat(family.name()).isIn(FontName.FIRA_SANS, FontName.JETBRAINS_MONO);
            assertThat(family.fallbacks()).containsExactly(FontName.AMIRI);
        });
        assertThat(ready.fontFamilies()).extracting(FontFamilyDefinition::name)
                .containsExactly(FontName.FIRA_SANS, FontName.JETBRAINS_MONO);
    }

    // ------------------------------------------------------------------ helpers

    private static boolean japanese(int codePoint) {
        Character.UnicodeBlock block = Character.UnicodeBlock.of(codePoint);
        return block == Character.UnicodeBlock.HIRAGANA
                || block == Character.UnicodeBlock.KATAKANA
                || block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS
                || block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION;
    }

    /** The Cyrillic letters and the symbols, without spaces and ASCII punctuation. */
    private static Set<Integer> expected() {
        return (CYRILLIC + SYMBOLS).codePoints()
                .filter(c -> c > 0x7F)
                .boxed()
                .collect(Collectors.toCollection(TreeSet::new));
    }

    private static double round(double value) {
        return Math.round(value * 100) / 100.0;
    }

    private Rendered render(String variant) throws Exception {
        Rendered cached = renders.get(variant);
        if (cached != null) {
            return cached;
        }
        MarkdownTheme base = variant.equals("dark") ? EmbeddedFontsTheme.dark() : EmbeddedFontsTheme.light();
        MarkdownTheme theme = MarkdownTheme.builder(base).imageResolver(images()).build();
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render(benchmark);
        Rendered result = new Rendered(rendered.diagnostics(), glyphs(rendered.toPdfBytes()),
                unzip(rendered.toDocxBytes()));
        renders.put(variant, result);
        return result;
    }

    private record Rendered(List<MarkdownDiagnostic> diagnostics, List<Glyph> glyphs, Map<String, byte[]> docx) {
    }

    /** An unknown address fails the render instead of being shown as alt text. */
    private static ImageResolver images() {
        byte[] landscape = resource("images/landscape.png");
        byte[] square = resource("images/square.png");
        return address -> switch (address) {
            case LANDSCAPE_URL -> Optional.of(landscape);
            case SQUARE_URL -> Optional.of(square);
            default -> throw new IllegalArgumentException("no local image for " + address);
        };
    }

    private static byte[] resource(String name) {
        try (InputStream in = EmbeddedFontsThemeTest.class.getResourceAsStream("/markdown/benchmark/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test resource " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, byte[]> unzip(byte[] docx) throws IOException {
        Map<String, byte[]> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                parts.put(entry.getName(), zip.readAllBytes());
            }
        }
        return parts;
    }

    // ------------------------------------------------------------------ PDF glyphs

    /** One painted character: its text, the font's base name, and whether the font drew it. */
    private record Glyph(int page, String text, String font, double x, double baseline, double width,
                         boolean noGlyph) {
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
                        glyphs.add(new Glyph(getCurrentPageNo(), text == null ? "�" : text, font.getName(),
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

    // ------------------------------------------------------------------ class loader

    /** This test's class path without the font artifact, loading every class itself. */
    private static URLClassLoader withoutFontArtifact() throws IOException {
        List<URL> urls = new ArrayList<>();
        for (String entry : classPath()) {
            if (!Paths.get(entry).getFileName().toString().startsWith("graph-compose-fonts")) {
                urls.add(Paths.get(entry).toUri().toURL());
            }
        }
        return new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader());
    }

    /** The class path entries; the test fork lists the real class path in java.class.path. */
    private static List<String> classPath() {
        List<String> entries = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!entry.isBlank()) {
                entries.add(entry);
            }
        }
        assertThat(entries).as("the class path lists the font artifact")
                .anyMatch(entry -> entry.contains("graph-compose-fonts"));
        return entries;
    }

    /** Calls a public static method in {@code loader}, rethrowing what it throws. */
    private static Object call(ClassLoader loader, Class<?> type, String method, Object... args) throws Exception {
        Thread thread = Thread.currentThread();
        ClassLoader previous = thread.getContextClassLoader();
        thread.setContextClassLoader(loader);
        try {
            Class<?>[] types = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) {
                types[i] = args[i].getClass();
            }
            return type.getMethod(method, types).invoke(null, args);
        } catch (InvocationTargetException thrown) {
            if (thrown.getCause() instanceof Exception exception) {
                throw exception;
            }
            throw thrown;
        } finally {
            thread.setContextClassLoader(previous);
        }
    }
}
