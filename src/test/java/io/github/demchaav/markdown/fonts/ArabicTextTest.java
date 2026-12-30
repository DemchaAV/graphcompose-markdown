package io.github.demchaav.markdown.fonts;

import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The embedded-fonts theme draws Arabic through its fallback chain to Amiri: the letters are
 * joined, the words of a line run right to left, and the PDF's text reads back in logical
 * order, in a paragraph, a heading, a list item, a table cell and a line that mixes scripts.
 * The missing-character diagnostic follows the same chain, and a document without Arabic is
 * drawn exactly as it was before the chain.
 *
 * <p>The direction of a whole paragraph is not set here: an all-Arabic paragraph is still
 * aligned to the left. Only the order inside a line is checked.</p>
 */
class ArabicTextTest {

    /** Three disjoint-letter words: in a right-to-left run the first is drawn rightmost. */
    private static final String FIRST = "كتب";
    private static final String SECOND = "سمع";
    private static final String THIRD = "حلو";

    /** A letter no bundled font draws: runic fehu, and an Egyptian hieroglyph. */
    private static final String RUNE = "ᚠ";
    private static final String HIEROGLYPH = "\uD80C\uDC00";

    // ------------------------------------------------------------------ drawing

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void drawsArabicInAmiriWithoutReplacement(String variant) throws Exception {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme(variant))
                .render("Arabic: " + FIRST + " " + SECOND + ".\n");
        List<Glyph> glyphs = glyphs(rendered.toPdfBytes());

        Set<Integer> arabic = new TreeSet<>();
        for (Glyph glyph : glyphs) {
            if (glyph.drawn() && glyph.face().equals("Amiri-Regular")) {
                glyph.text().codePoints().forEach(arabic::add);
            }
        }
        assertThat(arabic).as("every Arabic letter drawn in Amiri")
                .containsAll((FIRST + SECOND).codePoints().boxed().toList());
        assertThat(glyphs).as("nothing drawn as a replacement").allMatch(Glyph::drawn);
        assertThat(glyphs.stream().filter(g -> g.text().equals("A")).map(Glyph::face))
                .as("the Latin text stays in Fira Sans").containsOnly("FiraSans-Regular");
        assertThat(rendered.diagnostics()).isEmpty();
    }

    @Test
    void drawsAnotherCharacterFiraSansLacksInAmiriToo() throws Exception {
        // the prime is not in Fira Sans and is in Amiri: no longer a replacement, drawn in Amiri
        MarkdownComposer.Rendered rendered = render("An angle of 5′ here.\n");
        assertThat(faceOf(glyphs(rendered.toPdfBytes()), "′")).isEqualTo("Amiri-Regular");
        assertThat(rendered.diagnostics()).isEmpty();
    }

    @Test
    void joinsTheLettersOfAWord() throws Exception {
        // beh alone, then beh at the start and end of a word, then also in its middle: four forms
        List<Glyph> glyphs = glyphs(render("ب بب ببب\n").toPdfBytes());
        Set<Integer> beh = glyphs.stream()
                .filter(g -> g.text().equals("ب"))
                .map(Glyph::code)
                .collect(Collectors.toCollection(TreeSet::new));
        assertThat(glyphs.stream().filter(g -> g.text().equals("ب"))).hasSize(6);
        assertThat(beh).as("isolated, initial, medial and final forms are different glyphs").hasSize(4);
    }

    @Test
    void runsTheWordsOfALineRightToLeft() throws Exception {
        List<Glyph> glyphs = glyphs(render("Arabic: " + FIRST + " " + SECOND + " " + THIRD + " end\n")
                .toPdfBytes());
        double firstLeft = minX(glyphs, FIRST);
        double secondRight = maxX(glyphs, SECOND);
        double secondLeft = minX(glyphs, SECOND);
        double thirdRight = maxX(glyphs, THIRD);
        assertThat(firstLeft).as("the first word right of the second").isGreaterThan(secondRight);
        assertThat(secondLeft).as("the second word right of the third").isGreaterThan(thirdRight);
        // inside a word the first letter is drawn rightmost
        assertThat(x(glyphs, "ك")).isGreaterThan(x(glyphs, "ت"));
        assertThat(x(glyphs, "ت")).isGreaterThan(x(glyphs, "ب"));
        // the Latin text keeps its places on both sides of the Arabic run
        assertThat(x(glyphs, "A")).isLessThan(minX(glyphs, THIRD));
        assertThat(x(glyphs, "e")).isGreaterThan(maxX(glyphs, FIRST));
    }

    @Test
    void readsBackInLogicalOrderEverywhere() throws Exception {
        String md = """
                # عنوان المستند

                مرحبا بالعالم في المستند

                - عنصر القائمة الأول

                | Name | Value |
                |---|---|
                | Price | ريال سعودي |

                Mixed line: إنشاء المستندات and more text.

                Faces: **نص غامق** and *نص مائل* and ***نص غامق مائل***
                """;
        String text = text(render(md).toPdfBytes());
        // a paragraph's direction is not set, so a line is read back as laid out left to right: a
        // line that opens with Arabic, and its punctuation, are left to the paragraph direction
        assertThat(text).contains("عنوان المستند", "مرحبا بالعالم في المستند", "عنصر القائمة الأول",
                "Price ريال سعودي", "Mixed line: إنشاء المستندات and more text.",
                "Faces: نص غامق and نص مائل and نص غامق مائل");
    }

    @Test
    void drawsBoldAndItalicArabicInTheirOwnFaces() throws Exception {
        List<Glyph> glyphs = glyphs(render("**غامق** *مائل* ***خط***\n").toPdfBytes());
        assertThat(faceOf(glyphs, "غ")).isEqualTo("Amiri-Bold");
        assertThat(faceOf(glyphs, "ئ")).isEqualTo("Amiri-Italic");
        assertThat(faceOf(glyphs, "خ")).isEqualTo("Amiri-BoldItalic");
    }

    @Test
    void drawsArabicInACodeBlockThroughTheSameChain() throws Exception {
        MarkdownComposer.Rendered rendered = render("```\nlet s = \"" + FIRST + "\";\n```\n");
        List<Glyph> glyphs = glyphs(rendered.toPdfBytes());
        assertThat(faceOf(glyphs, "ك")).isEqualTo("Amiri-Regular");
        assertThat(faceOf(glyphs, "l")).isEqualTo("JetBrainsMono-Regular");
        assertThat(rendered.diagnostics()).isEmpty();
    }

    /**
     * An engine limit, not this library's: inline code (a highlight chip) that mixes Latin and
     * Arabic is drawn in the right order but reads back from the PDF reversed. When the engine
     * fixes it this test fails; then assert the logical order instead.
     */
    @Test
    void inlineCodeWithArabicReadsBackReversedEngineLimit() throws Exception {
        MarkdownComposer.Rendered rendered = render("Before `code العربية end` after.\n");
        String text = text(rendered.toPdfBytes());
        assertThat(text).contains("dne العربية edoc").doesNotContain("code العربية end");
        assertThat(rendered.diagnostics()).isEmpty();
    }

    // ------------------------------------------------------------------ diagnostics

    @Test
    void reportsOnlyWhatNoFontInTheChainDraws() throws Exception {
        String md = "# " + FIRST + " " + RUNE + "\n\n"
                + SECOND + " " + RUNE + " " + HIEROGLYPH + " **" + THIRD + RUNE + "** *" + FIRST + RUNE
                + "* ***" + SECOND + RUNE + "***\n\n"
                + "- " + THIRD + " " + HIEROGLYPH + "\n\n"
                + "| A | B |\n|---|---|\n| " + FIRST + " | " + RUNE + " |\n\n"
                + "Code `" + SECOND + "` here.\n\n"
                + "```\n" + THIRD + " " + RUNE + "\n```\n";
        MarkdownComposer.Rendered rendered = render(md);
        Set<Integer> reported = new TreeSet<>();
        Set<String> faces = new TreeSet<>();
        for (MarkdownDiagnostic diagnostic : rendered.diagnostics()) {
            MissingGlyph glyph = (MissingGlyph) diagnostic;
            reported.add(glyph.codePoint());
            faces.add(glyph.font());
        }
        assertThat(reported).as("Arabic is drawn; the rune and the hieroglyph are not")
                .containsExactlyInAnyOrder(RUNE.codePointAt(0), HIEROGLYPH.codePointAt(0));
        assertThat(faces).as("reported in the face that draws the replacement")
                .contains("FiraSans-Regular", "FiraSans-Bold", "FiraSans-Italic", "FiraSans-BoldItalic",
                        "JetBrainsMono-Regular");
        assertThat(predicted(rendered.diagnostics())).as("the diagnostics count what the PDF replaces")
                .isEqualTo(replaced(rendered.toPdfBytes()));
    }

    @Test
    void walksTheChainInTheTextsOwnFace() throws Exception {
        // Arabic mathematical alef is in Amiri's regular face and not in its bold one: drawn in
        // regular text, replaced and reported in bold text, as the engine draws it
        String alef = "\uD83B\uDE00";
        MarkdownComposer.Rendered rendered = render("Plain " + alef + " and **bold " + alef + "**\n");
        List<MarkdownDiagnostic> diagnostics = rendered.diagnostics();
        assertThat(diagnostics).hasSize(1);
        MissingGlyph glyph = (MissingGlyph) diagnostics.get(0);
        assertThat(glyph.codePoint()).isEqualTo(alef.codePointAt(0));
        assertThat(glyph.font()).isEqualTo("FiraSans-Bold");
        assertThat(predicted(diagnostics)).isEqualTo(replaced(rendered.toPdfBytes()));
    }

    @Test
    void checksTheFooterWithoutTheChainAsTheEngineDrawsIt() throws Exception {
        // a theme whose Helvetica falls back to Amiri: the body's Arabic is drawn, the footer's is
        // not, since the engine draws the footer in its own font alone
        MarkdownTheme base = DefaultMarkdownTheme.light();
        FontFamilyDefinition helvetica = DefaultFonts.bundledFamilies().stream()
                .filter(family -> family.name().equals(FontName.HELVETICA)).findFirst().orElseThrow();
        MarkdownTheme theme = MarkdownTheme.builder(base)
                .tokens(base.tokens().withFooter(FooterTokens.pageNumbers().withCenterText(SECOND)))
                .fontFamily(helvetica.withFallbacks(List.of(FontName.AMIRI)))
                .build();
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render(FIRST + "\n");
        byte[] pdf = rendered.toPdfBytes();

        assertThat(rendered.diagnostics()).extracting(d -> ((MissingGlyph) d).codePoint())
                .containsExactlyInAnyOrderElementsOf(SECOND.codePoints().boxed().toList());
        assertThat(predicted(rendered.diagnostics())).isEqualTo(replaced(pdf));
        assertThat(faceOf(glyphs(pdf), "ك")).as("the body's Arabic").isEqualTo("Amiri-Regular");
    }

    /** With a font artifact that has no Amiri (1.0.0), the theme keeps no chain and renders. */
    @Test
    void withoutAmiriTheThemeRendersAndReportsArabicAsBefore() throws Exception {
        try (URLClassLoader hidden = withoutAmiri()) {
            assertThat(hidden.getResource("fonts/google/amiri/Amiri-Regular.ttf")).as("Amiri is hidden").isNull();
            assertThat(hidden.getResource("fonts/google/firasans/FiraSans-Regular.ttf")).isNotNull();
            Class<?> probe = Class.forName(WithoutAmiri.class.getName(), true, hidden);
            assertThat(probe.getClassLoader()).isSameAs(hidden);
            Thread thread = Thread.currentThread();
            ClassLoader previous = thread.getContextClassLoader();
            thread.setContextClassLoader(hidden);
            try {
                assertThat(probe.getMethod("render").invoke(null))
                        .isEqualTo("families=0 pdf=yes missing=" + new TreeSet<>(FIRST.codePoints().boxed().toList()));
            } finally {
                thread.setContextClassLoader(previous);
            }
        }
    }

    /** Runs inside the class loader that hides Amiri. */
    public static final class WithoutAmiri {
        private WithoutAmiri() {
        }

        /**
         * Renders Arabic in the embedded-fonts theme.
         *
         * @return the theme's font registrations, whether the PDF was written, and the reported code points
         */
        public static String render() {
            MarkdownTheme theme = EmbeddedFontsTheme.light();
            MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render(FIRST + "\n");
            byte[] pdf = rendered.toPdfBytes();
            Set<Integer> missing = new TreeSet<>();
            rendered.diagnostics().forEach(d -> missing.add(((MissingGlyph) d).codePoint()));
            return "families=" + theme.fontFamilies().size() + " pdf=" + (pdf.length > 0 ? "yes" : "no")
                    + " missing=" + missing;
        }
    }

    @Test
    void strictModeAcceptsArabicAndRefusesARune() throws Exception {
        MarkdownComposer strict = MarkdownComposer.builder().theme(EmbeddedFontsTheme.light()).strictMode(true).build();

        byte[] pdf = strict.render("# " + FIRST + "\n\n**" + SECOND + "** *" + THIRD + "*\n").toPdfBytes();
        assertThat(text(pdf)).contains(FIRST, SECOND, THIRD);

        assertThatThrownBy(() -> strict.render(FIRST + " " + RUNE + "\n").toPdfBytes())
                .isInstanceOf(MarkdownDiagnosticsException.class)
                .satisfies(thrown -> assertThat(((MarkdownDiagnosticsException) thrown).diagnostics())
                        .extracting(d -> ((MissingGlyph) d).codePoint())
                        .containsExactly(RUNE.codePointAt(0)));
    }

    // ------------------------------------------------------------------ DOCX

    @Test
    void namesAmiriOnTheArabicRunsOfTheDocx() throws Exception {
        Map<String, byte[]> parts = unzip(render("Arabic: " + FIRST + " " + SECOND + ".\n").toDocxBytes());
        String document = new String(parts.get("word/document.xml"), StandardCharsets.UTF_8);
        Map<String, String> fontOfRun = new HashMap<>();
        Matcher runs = Pattern.compile("<w:r(?:\\s[^>]*)?>(.*?)</w:r>").matcher(document);
        while (runs.find()) {
            Matcher font = Pattern.compile("<w:rFonts w:ascii=\"([^\"]+)\"").matcher(runs.group(1));
            Matcher text = Pattern.compile("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>").matcher(runs.group(1));
            if (text.find()) {
                fontOfRun.put(text.group(1), font.find() ? font.group(1) : "(style)");
            }
        }
        // each word is a run in Amiri; the space between them is drawn by the text's own font
        assertThat(fontOfRun).containsEntry(FIRST, "Amiri").containsEntry(SECOND, "Amiri")
                .containsEntry("Arabic: ", "(style)").containsEntry(" ", "(style)");
        assertThat(new String(parts.get("word/fontTable.xml"), StandardCharsets.UTF_8))
                .containsPattern("<w:font w:name=\"Amiri\"><w:embedRegular ");
    }

    // ------------------------------------------------------------------ without Arabic

    /**
     * The benchmark without its Arabic line (it keeps Cyrillic, Japanese, emoji, code, tables
     * and images) gives the same PDF text and pixels, and the same DOCX parts, as the theme
     * without the chain; the DOCX does not gain Amiri.
     */
    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void leavesADocumentWithoutArabicAsItWas(String variant) throws Exception {
        String md = benchmarkWithoutArabic();
        MarkdownTheme chained = MarkdownTheme.builder(theme(variant)).imageResolver(images()).build();
        assertThat(chained.fontFamilies()).as("the theme carries the chain").isNotEmpty();
        MarkdownTheme unchained = MarkdownTheme.builder(DefaultMarkdownTheme.of(chained.tokens()))
                .imageResolver(images()).build();
        assertThat(unchained.fontFamilies()).isEmpty();

        MarkdownComposer.Rendered before = MarkdownComposer.create(unchained).render(md);
        MarkdownComposer.Rendered after = MarkdownComposer.create(chained).render(md);
        byte[] beforePdf = before.toPdfBytes();
        byte[] afterPdf = after.toPdfBytes();
        assertThat(text(afterPdf)).isEqualTo(text(beforePdf));
        List<int[]> beforePages = pixels(beforePdf);
        List<int[]> afterPages = pixels(afterPdf);
        assertThat(afterPages).as("pages").hasSameSizeAs(beforePages);
        for (int page = 0; page < beforePages.size(); page++) {
            int[] was = beforePages.get(page);
            int[] is = afterPages.get(page);
            long differing = java.util.stream.IntStream.range(0, was.length).filter(i -> was[i] != is[i]).count();
            assertThat(differing).as("pixels changed on page " + (page + 1)).isZero();
        }
        assertThat(after.diagnostics()).as("the same characters reported")
                .usingRecursiveFieldByFieldElementComparator().isEqualTo(before.diagnostics());

        Map<String, byte[]> beforeDocx = unzip(before.toDocxBytes());
        Map<String, byte[]> afterDocx = unzip(after.toDocxBytes());
        beforeDocx.remove("docProps/core.xml");
        afterDocx.remove("docProps/core.xml");
        assertThat(afterDocx.keySet()).isEqualTo(beforeDocx.keySet());
        for (String part : beforeDocx.keySet()) {
            assertThat(afterDocx.get(part)).as(part).isEqualTo(beforeDocx.get(part));
        }
        assertThat(new String(afterDocx.get("word/fontTable.xml"), StandardCharsets.UTF_8))
                .doesNotContain("Amiri");
    }

    // ------------------------------------------------------------------ helpers

    /** This test's class path, loading every class itself and hiding Amiri's font files. */
    private static URLClassLoader withoutAmiri() throws IOException {
        List<URL> urls = new ArrayList<>();
        for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
            if (!entry.isBlank()) {
                urls.add(Paths.get(entry).toUri().toURL());
            }
        }
        return new URLClassLoader(urls.toArray(URL[]::new), ClassLoader.getPlatformClassLoader()) {
            @Override
            public URL findResource(String name) {
                return name.contains("fonts/google/amiri/") ? null : super.findResource(name);
            }

            @Override
            public java.util.Enumeration<URL> findResources(String name) throws IOException {
                return name.contains("fonts/google/amiri/")
                        ? java.util.Collections.emptyEnumeration() : super.findResources(name);
            }
        };
    }

    private static MarkdownTheme theme(String variant) {
        return variant.equals("dark") ? EmbeddedFontsTheme.dark() : EmbeddedFontsTheme.light();
    }

    private static MarkdownComposer.Rendered render(String markdown) {
        return MarkdownComposer.create(EmbeddedFontsTheme.light()).render(markdown);
    }

    private static String benchmarkWithoutArabic() {
        String benchmark = new String(resource("rendering-benchmark.md"), StandardCharsets.UTF_8);
        StringBuilder kept = new StringBuilder();
        int dropped = 0;
        for (String line : benchmark.split("\n", -1)) {
            if (line.codePoints().anyMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.ARABIC)) {
                dropped++;
            } else {
                kept.append(line).append('\n');
            }
        }
        assertThat(dropped).as("the benchmark's one Arabic line").isEqualTo(1);
        return kept.toString();
    }

    private static ImageResolver images() {
        byte[] landscape = resource("images/landscape.png");
        byte[] square = resource("images/square.png");
        return address -> address.contains("unsplash") ? Optional.of(landscape)
                : address.contains("GitHub-Mark") ? Optional.of(square) : Optional.empty();
    }

    private static byte[] resource(String name) {
        try (InputStream in = ArabicTextTest.class.getResourceAsStream("/markdown/benchmark/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test resource " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, Integer> predicted(List<MarkdownDiagnostic> diagnostics) {
        Map<String, Integer> perFont = new TreeMap<>();
        for (MarkdownDiagnostic d : diagnostics) {
            MissingGlyph g = (MissingGlyph) d;
            perFont.merge(g.font(), g.occurrences(), Integer::sum);
        }
        return perFont;
    }

    /** The replacement glyphs the PDF draws, per font. */
    private static Map<String, Integer> replaced(byte[] pdf) throws IOException {
        Map<String, Integer> perFont = new TreeMap<>();
        for (Glyph glyph : glyphs(pdf)) {
            if (!glyph.drawn()) {
                perFont.merge(glyph.face(), 1, Integer::sum);
            }
        }
        return perFont;
    }

    private static String text(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static List<int[]> pixels(byte[] pdf) throws IOException {
        List<int[]> pages = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFRenderer renderer = new PDFRenderer(document);
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                BufferedImage image = renderer.renderImageWithDPI(page, 50);
                pages.add(image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth()));
            }
        }
        return pages;
    }

    private static Map<String, byte[]> unzip(byte[] docx) throws IOException {
        Map<String, byte[]> parts = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                parts.put(entry.getName(), zip.readAllBytes());
            }
        }
        return parts;
    }

    private static String faceOf(List<Glyph> glyphs, String letter) {
        Set<String> faces = glyphs.stream().filter(g -> g.text().equals(letter)).map(Glyph::face)
                .collect(Collectors.toSet());
        assertThat(faces).as("faces of " + letter).hasSize(1);
        return faces.iterator().next();
    }

    private static double x(List<Glyph> glyphs, String letter) {
        List<Glyph> found = glyphs.stream().filter(g -> g.text().equals(letter)).toList();
        assertThat(found).as("glyphs of " + letter).hasSize(1);
        return found.get(0).x();
    }

    private static double minX(List<Glyph> glyphs, String word) {
        return ofWord(glyphs, word).stream().mapToDouble(Glyph::x).min().orElseThrow();
    }

    private static double maxX(List<Glyph> glyphs, String word) {
        return ofWord(glyphs, word).stream().mapToDouble(g -> g.x() + g.width()).max().orElseThrow();
    }

    private static List<Glyph> ofWord(List<Glyph> glyphs, String word) {
        List<Glyph> found = glyphs.stream().filter(g -> word.contains(g.text())).toList();
        assertThat(found).as("glyphs of " + word).hasSize(word.length());
        return found;
    }

    /** One painted glyph: its text, code, face (subset prefix removed) and position. */
    private record Glyph(String text, int code, String face, double x, double width, boolean noGlyph) {
        boolean drawn() {
            return !noGlyph && !text.equals("?");
        }
    }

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
                        String name = font.getName();
                        glyphs.add(new Glyph(text == null ? "�" : text, code, name.substring(name.indexOf('+') + 1),
                                matrix.getTranslateX(), displacement.getX() * matrix.getScalingFactorX(), noGlyph));
                    }
                    super.showGlyph(matrix, font, code, displacement);
                }
            };
            reader.writeText(document, new StringWriter());
        }
        return glyphs;
    }
}
