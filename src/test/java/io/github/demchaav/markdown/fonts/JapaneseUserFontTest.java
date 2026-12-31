package io.github.demchaav.markdown.fonts;

import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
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
 * Japanese is drawn once the user registers a font for it the way {@code docs/font-research.md}
 * documents, with public API only: the user's family is added to the embedded-fonts theme and
 * Fira Sans and JetBrains Mono are registered again with the chain {@code [Amiri, the user's
 * font]}.
 *
 * <p>No Japanese font ships with the library or with this test. The stand-in for "the user's
 * font" is Gothic A1 from {@code graph-compose-fonts} (OFL), extracted to temporary files so it
 * is registered from paths, as a user's font would be. It is a Korean font that happens to
 * draw every hiragana and katakana letter and no kanji, which lets one font show both sides: kana
 * drawn through the user's font, a kanji that no font of the chain draws still reported.</p>
 */
class JapaneseUserFontTest {

    /** Hiragana and katakana only, no space: Gothic A1 draws every letter of it. */
    private static final String KANA = "ひらがなとカタカナでかいたながいぶんしょうです";

    /** A kanji: Gothic A1, Fira Sans and Amiri all lack it. */
    private static final String KANJI = "日";

    private static final String ARABIC = "كتب";

    private static final String USER_FAMILY = "Your Font";

    @TempDir
    static Path fonts;

    private static Path regular;
    private static Path bold;

    @BeforeAll
    static void extractTheStandInFont() throws IOException {
        regular = extract("GothicA1-Regular.ttf");
        bold = extract("GothicA1-Bold.ttf");
    }

    // ------------------------------------------------------------------ the documented steps

    // docs:begin
    static MarkdownTheme withUserFont(MarkdownTheme base, String family, Path regular, Path bold) {
        FontName userFont = FontName.of(family);
        List<FontName> chain = List.of(FontName.AMIRI, userFont); // restate Amiri: the chain is replaced
        MarkdownTheme.Builder theme = MarkdownTheme.builder(base)
                .fontFamily(FontFamilyDefinition.files(userFont, regular).boldPath(bold).build());
        for (FontFamilyDefinition bundled : DefaultFonts.googleFamilies()) {
            if (bundled.name().equals(FontName.FIRA_SANS) || bundled.name().equals(FontName.JETBRAINS_MONO)) {
                theme.fontFamily(bundled.withFallbacks(chain));
            }
        }
        return theme.build();
    }
    // docs:end

    @Test
    void theDocumentedExampleIsTheOneThisTestRuns() throws IOException {
        String source = Files.readString(Path.of("src", "test", "java", "io", "github", "demchaav", "markdown",
                "fonts", "JapaneseUserFontTest.java"), StandardCharsets.UTF_8).replace("\r\n", "\n");
        String steps = source.substring(source.indexOf("// docs:begin\n") + "// docs:begin\n".length(),
                source.indexOf("    // docs:end"));
        String unindented = Arrays.stream(steps.split("\n", -1))
                .map(line -> line.startsWith("    ") ? line.substring(4) : line)
                .collect(Collectors.joining("\n"));
        String doc = Files.readString(Path.of("docs", "font-research.md"), StandardCharsets.UTF_8)
                .replace("\r\n", "\n");
        assertThat(doc).as("docs/font-research.md shows the steps this test runs, verbatim")
                .contains("```java\n" + unindented + "```\n");
    }

    // ------------------------------------------------------------------ PDF

    @Test
    void drawsKanaInTheUsersFontAndBreaksBetweenTheLetters() throws Exception {
        String paragraph = KANA.repeat(4);
        MarkdownComposer.Rendered rendered = render(paragraph + "\n\nLatin text after it.\n");
        byte[] pdf = rendered.toPdfBytes();
        List<Glyph> glyphs = glyphs(pdf);

        List<Glyph> kana = glyphs.stream().filter(g -> isKana(g.text())).toList();
        assertThat(kana).as("every kana letter is drawn").hasSize(paragraph.length());
        assertThat(kana).as("drawn, not replaced").allMatch(Glyph::drawn);
        assertThat(kana.stream().map(Glyph::face).collect(Collectors.toSet()))
                .as("in the user's font").containsOnly("GothicA1-Regular");
        assertThat(glyphs.stream().filter(g -> g.text().equals("L")).map(Glyph::face))
                .as("the Latin text stays in Fira Sans").containsOnly("FiraSans-Regular");

        List<String> lines = lines(kana);
        assertThat(lines).as("a paragraph with no space wraps").hasSizeGreaterThan(2);
        assertThat(String.join("", lines)).as("in reading order, nothing lost").isEqualTo(paragraph);
        assertThat(lines.get(1)).as("the second line is as full as the first").hasSize(lines.get(0).length());

        assertThat(text(pdf).replaceAll("\\s", "")).as("the text reads back whole and in order")
                .contains(paragraph);
        assertThat(rendered.diagnostics()).isEmpty();
    }

    /**
     * An engine limit, not this library's: the engine breaks a line only at a space, and breaks
     * a run of letters with no space only when the run is wider than a whole line. So a kana
     * run after "Kana: " does not start beside it: the run moves whole to the next line, and
     * only then is broken between its letters, leaving the first line short. When the engine
     * breaks between CJK letters this test fails; then assert the run starts on the first line.
     */
    @Test
    void aKanaRunAfterLatinTextStartsOnTheNextLineEngineLimit() throws Exception {
        List<Glyph> glyphs = glyphs(render("Kana: " + KANA.repeat(4) + "\n").toPdfBytes());
        double label = glyphs.stream().filter(g -> g.text().equals("K")).findFirst().orElseThrow().y();
        double firstKana = glyphs.stream().filter(g -> isKana(g.text())).findFirst().orElseThrow().y();
        assertThat(firstKana).as("the kana start one line below 'Kana:'").isGreaterThan(label + 10);
        assertThat(lines(glyphs.stream().filter(g -> isKana(g.text())).toList()).get(0))
                .as("then fill a whole line").hasSizeGreaterThan(KANA.length());
    }

    @Test
    void drawsBoldKanaInTheBoldFile() throws Exception {
        List<Glyph> glyphs = glyphs(render("**" + KANA + "**\n").toPdfBytes());
        assertThat(glyphs.stream().filter(g -> isKana(g.text())).map(Glyph::face).collect(Collectors.toSet()))
                .containsOnly("GothicA1-Bold");
    }

    @Test
    void drawsKanaInHeadingsListsTablesAndCode() throws Exception {
        String md = "# " + KANA + "\n\n- " + KANA + "\n\n| A |\n|---|\n| " + KANA + " |\n\n"
                + "Code `" + KANA + "` here.\n\n```\nq" + KANA + "\n```\n";
        MarkdownComposer.Rendered rendered = render(md);
        List<Glyph> glyphs = glyphs(rendered.toPdfBytes());
        assertThat(glyphs.stream().filter(g -> g.text().equals("q")).map(Glyph::face))
                .as("the code block is drawn in JetBrains Mono, so its kana come through its chain")
                .containsOnly("JetBrainsMono-Regular");
        List<Glyph> kana = glyphs.stream().filter(g -> isKana(g.text())).toList();
        assertThat(kana).hasSize(5 * KANA.length()).allMatch(Glyph::drawn);
        assertThat(kana.stream().map(Glyph::face).collect(Collectors.toSet()))
                .containsOnly("GothicA1-Regular", "GothicA1-Bold");
        assertThat(rendered.diagnostics()).isEmpty();
    }

    @Test
    void stillDrawsArabicInAmiriBesideTheUsersFont() throws Exception {
        MarkdownComposer.Rendered rendered = render("Mixed: " + ARABIC + " " + KANA + "\n");
        List<Glyph> glyphs = glyphs(rendered.toPdfBytes());
        assertThat(glyphs).allMatch(Glyph::drawn);
        assertThat(glyphs.stream().filter(g -> ARABIC.contains(g.text())).map(Glyph::face).collect(Collectors.toSet()))
                .containsOnly("Amiri-Regular");
        assertThat(glyphs.stream().filter(g -> isKana(g.text())).map(Glyph::face).collect(Collectors.toSet()))
                .containsOnly("GothicA1-Regular");
        assertThat(rendered.diagnostics()).isEmpty();
    }

    /** The first limit the example names: a chain without Amiri turns the theme's Arabic back into '?'. */
    @Test
    void aChainWithoutAmiriLosesArabic() throws Exception {
        FontName userFont = FontName.of(USER_FAMILY);
        MarkdownTheme.Builder builder = MarkdownTheme.builder(EmbeddedFontsTheme.light())
                .fontFamily(FontFamilyDefinition.files(userFont, regular).boldPath(bold).build());
        for (FontFamilyDefinition bundled : DefaultFonts.googleFamilies()) {
            if (bundled.name().equals(FontName.FIRA_SANS) || bundled.name().equals(FontName.JETBRAINS_MONO)) {
                builder.fontFamily(bundled.withFallbacks(List.of(userFont)));
            }
        }
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(builder.build()).render(ARABIC + " " + KANA + "\n");
        assertThat(rendered.diagnostics()).extracting(d -> ((MissingGlyph) d).codePoint())
                .containsExactlyInAnyOrderElementsOf(ARABIC.codePoints().boxed().toList());
        assertThat(glyphs(rendered.toPdfBytes()).stream().filter(g -> isKana(g.text())))
                .as("the kana are still drawn").allMatch(Glyph::drawn).isNotEmpty();
    }

    // ------------------------------------------------------------------ diagnostics

    @Test
    void reportsAKanjiNoFontOfTheChainDraws() throws Exception {
        MarkdownComposer.Rendered rendered = render(KANA + KANJI + "\n\n**" + KANJI + "**\n");
        Set<Integer> reported = new TreeSet<>();
        Set<String> faces = new TreeSet<>();
        for (MarkdownDiagnostic diagnostic : rendered.diagnostics()) {
            MissingGlyph glyph = (MissingGlyph) diagnostic;
            reported.add(glyph.codePoint());
            faces.add(glyph.font());
        }
        assertThat(reported).as("the kana are drawn, the kanji is not").containsExactly(KANJI.codePointAt(0));
        assertThat(faces).containsExactly("FiraSans-Bold", "FiraSans-Regular");
        assertThat(predicted(rendered.diagnostics())).as("the diagnostics count what the PDF replaces")
                .isEqualTo(replaced(rendered.toPdfBytes()));
    }

    @Test
    void strictModeAcceptsKanaAndRefusesAKanji() throws Exception {
        MarkdownComposer strict = MarkdownComposer.builder().theme(theme()).strictMode(true).build();

        assertThat(text(strict.render("# " + KANA + "\n\n" + ARABIC + " " + KANA + "\n").toPdfBytes()))
                .contains(KANA, ARABIC);

        assertThatThrownBy(() -> strict.render(KANA + KANJI + "\n").toPdfBytes())
                .isInstanceOf(MarkdownDiagnosticsException.class)
                .satisfies(thrown -> assertThat(((MarkdownDiagnosticsException) thrown).diagnostics())
                        .extracting(d -> ((MissingGlyph) d).codePoint())
                        .containsExactly(KANJI.codePointAt(0)));
    }

    // ------------------------------------------------------------------ DOCX

    @Test
    void namesTheUsersFontOnTheKanaRunsOfTheDocx() throws Exception {
        Map<String, byte[]> parts = unzip(render("Kana: " + KANA + " and " + ARABIC + "\n").toDocxBytes());
        String document = new String(parts.get("word/document.xml"), StandardCharsets.UTF_8);
        Map<String, String> fontOfRun = new TreeMap<>();
        Matcher runs = Pattern.compile("<w:r(?:\\s[^>]*)?>(.*?)</w:r>").matcher(document);
        while (runs.find()) {
            Matcher font = Pattern.compile("<w:rFonts w:ascii=\"([^\"]+)\"").matcher(runs.group(1));
            Matcher text = Pattern.compile("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>").matcher(runs.group(1));
            if (text.find()) {
                fontOfRun.put(text.group(1), font.find() ? font.group(1) : "(style)");
            }
        }
        assertThat(fontOfRun).containsEntry(KANA, USER_FAMILY).containsEntry(ARABIC, "Amiri");
        String fontTable = new String(parts.get("word/fontTable.xml"), StandardCharsets.UTF_8);
        assertThat(fontTable).containsPattern("<w:font w:name=\"" + USER_FAMILY + "\"><w:embedRegular ");
    }


    /**
     * The limit the documented example names: the DOCX embeds the font file once for each face
     * the document uses, also when two faces share one file. With a regular and a bold file,
     * italic text embeds the regular file a second time. When the engine embeds a shared file
     * once this test fails; then correct the limit in docs/font-research.md.
     */
    @Test
    void theDocxEmbedsTheFileOnceForEachFaceItUses() throws Exception {
        Map<String, byte[]> parts = unzip(render("Kana " + KANA + " **" + KANA + "** *" + KANA + "*\n").toDocxBytes());
        String fontTable = new String(parts.get("word/fontTable.xml"), StandardCharsets.UTF_8);
        Matcher entry = Pattern.compile("<w:font w:name=\"" + USER_FAMILY + "\">(.*?)</w:font>").matcher(fontTable);
        assertThat(entry.find()).as("the user's font in the font table").isTrue();
        Map<String, String> idOfFace = new TreeMap<>();
        Matcher embed = Pattern.compile("<w:embed(\\w+) r:id=\"([^\"]+)\"").matcher(entry.group(1));
        while (embed.find()) {
            idOfFace.put(embed.group(1), embed.group(2));
        }
        assertThat(idOfFace).as("a part for each face the text uses").containsOnlyKeys("Regular", "Bold", "Italic");
        String rels = new String(parts.get("word/_rels/fontTable.xml.rels"), StandardCharsets.UTF_8);
        Map<String, byte[]> fileOfFace = new TreeMap<>();
        idOfFace.forEach((face, id) -> {
            Matcher target = Pattern.compile("Id=\"" + id + "\" Target=\"([^\"]+)\"").matcher(rels);
            assertThat(target.find()).as("the part of " + face).isTrue();
            fileOfFace.put(face, parts.get("word/" + target.group(1)));
        });
        assertThat(fileOfFace.get("Italic")).as("italic is the regular file, embedded again")
                .isEqualTo(fileOfFace.get("Regular"));
        assertThat(Files.size(bold)).as("the two files tell apart by size").isNotEqualTo(Files.size(regular));
        assertThat(fileOfFace.get("Bold")).as("bold is the bold file").hasSize((int) Files.size(bold));
        assertThat(fileOfFace.get("Regular")).as("embedded whole, obfuscated as the format requires")
                .hasSize((int) Files.size(regular));
    }

    // ------------------------------------------------------------------ without Japanese

    /**
     * The benchmark without its Japanese line gives the same PDF text and pixels with the user's
     * font registered as without it, and the same DOCX parts but one: the DOCX may also embed the
     * user's font, whole, for the list markers the body font lacks, though no text uses it.
     */
    @Test
    void leavesADocumentWithoutJapaneseAsItWas() throws Exception {
        String md = benchmarkWithoutJapanese();
        MarkdownTheme withFont = MarkdownTheme.builder(theme()).imageResolver(images()).build();
        MarkdownTheme without = MarkdownTheme.builder(EmbeddedFontsTheme.light()).imageResolver(images()).build();

        MarkdownComposer.Rendered before = MarkdownComposer.create(without).render(md);
        MarkdownComposer.Rendered after = MarkdownComposer.create(withFont).render(md);
        byte[] beforePdf = before.toPdfBytes();
        byte[] afterPdf = after.toPdfBytes();
        assertThat(text(afterPdf)).isEqualTo(text(beforePdf));
        List<int[]> beforePages = pixels(beforePdf);
        List<int[]> afterPages = pixels(afterPdf);
        assertThat(afterPages).as("pages").hasSameSizeAs(beforePages);
        for (int page = 0; page < beforePages.size(); page++) {
            assertThat(afterPages.get(page)).as("pixels of page " + (page + 1)).isEqualTo(beforePages.get(page));
        }
        assertThat(after.diagnostics()).as("the same characters reported")
                .usingRecursiveFieldByFieldElementComparator().isEqualTo(before.diagnostics());

        Map<String, byte[]> beforeDocx = unzip(before.toDocxBytes());
        Map<String, byte[]> afterDocx = unzip(after.toDocxBytes());
        beforeDocx.remove("docProps/core.xml");
        afterDocx.remove("docProps/core.xml");
        // One thing may differ: the DOCX writer embeds a fallback for the markers of a Word list
        // that the body font lacks. The body font here (Fira Sans) has no ◦ or ▪, which a nested
        // bulleted list uses at its second and third levels, and none of the ☐ and ☑ a task list
        // carries as its marker's value although its box is drawn; so the writer embeds the first
        // fallback that has them, which is the user font (about 2.3 MB for Gothic A1). A list of
        // plain • bullets or a numbered list adds nothing. Nothing names the font, and the
        // document is otherwise the same part for part. A writer that embeds no font for these
        // markers passes as well.
        String numbering = new String(afterDocx.get("word/numbering.xml"), StandardCharsets.UTF_8);
        Set<String> added = new TreeSet<>(afterDocx.keySet());
        added.removeAll(beforeDocx.keySet());
        assertThat(added).as("the parts added").hasSizeLessThanOrEqualTo(1)
                .allMatch(part -> part.matches("word/fonts/font\\d+\\.odttf"));
        if (!added.isEmpty()) {
            assertThat(numbering).as("the bullets the user font is embedded for").contains("\u25E6", "\u25AA");
        }
        assertThat(afterDocx.keySet()).as("no part removed").containsAll(beforeDocx.keySet());
        String fontFile = added.isEmpty() ? "\u0000" : added.iterator().next().substring("word/".length());
        for (String part : beforeDocx.keySet()) {
            if (part.equals("word/fontTable.xml")) {
                continue;
            }
            if (part.equals("word/_rels/fontTable.xml.rels")) {
                assertThat(new String(afterDocx.get(part), StandardCharsets.UTF_8)
                        .replaceFirst("<Relationship [^>]*Target=\"" + Pattern.quote(fontFile) + "\"[^>]*/>", ""))
                        .as("the font table's links but for the font added")
                        .isEqualTo(new String(beforeDocx.get(part), StandardCharsets.UTF_8));
                continue;
            }
            assertThat(afterDocx.get(part)).as(part).isEqualTo(beforeDocx.get(part));
        }
        String fontTable = new String(afterDocx.get("word/fontTable.xml"), StandardCharsets.UTF_8);
        assertThat(withoutFont(fontTable, USER_FAMILY)).as("the font table but for the user font")
                .isEqualTo(new String(beforeDocx.get("word/fontTable.xml"), StandardCharsets.UTF_8));
        assertThat(new String(afterDocx.get("word/document.xml"), StandardCharsets.UTF_8) + numbering)
                .as("no run or list level names the user font").doesNotContain(USER_FAMILY);
    }

    /** {@code fontTable} without the {@code w:font} entry of {@code family}. */
    private static String withoutFont(String fontTable, String family) {
        return fontTable.replaceFirst("(?s)<w:font w:name=\"" + Pattern.quote(family) + "\">.*?</w:font>", "");
    }

    // ------------------------------------------------------------------ helpers

    private static MarkdownTheme theme() {
        return withUserFont(EmbeddedFontsTheme.light(), USER_FAMILY, regular, bold);
    }

    private static MarkdownComposer.Rendered render(String markdown) {
        return MarkdownComposer.create(theme()).render(markdown);
    }

    /** The text of each line, top to bottom. */
    private static List<String> lines(List<Glyph> glyphs) {
        return glyphs.stream()
                .collect(Collectors.groupingBy(g -> Math.rint(g.y()), TreeMap::new,
                        Collectors.mapping(Glyph::text, Collectors.joining())))
                .values().stream().toList();
    }

    private static boolean isKana(String text) {
        return text.codePoints().allMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.HIRAGANA
                || Character.UnicodeBlock.of(c) == Character.UnicodeBlock.KATAKANA) && !text.isEmpty();
    }

    private static Path extract(String file) throws IOException {
        try (InputStream in = JapaneseUserFontTest.class.getResourceAsStream("/fonts/google/gothica1/" + file)) {
            assertThat(in).as(file + " from graph-compose-fonts").isNotNull();
            Path target = fonts.resolve(file);
            Files.copy(in, target);
            return target;
        }
    }

    private static String benchmarkWithoutJapanese() {
        String benchmark = new String(resource("rendering-benchmark.md"), StandardCharsets.UTF_8);
        StringBuilder kept = new StringBuilder();
        int dropped = 0;
        for (String line : benchmark.split("\n", -1)) {
            if (line.codePoints().anyMatch(c -> Character.UnicodeBlock.of(c) == Character.UnicodeBlock.HIRAGANA
                    || Character.UnicodeBlock.of(c) == Character.UnicodeBlock.KATAKANA
                    || Character.UnicodeBlock.of(c) == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS)) {
                dropped++;
            } else {
                kept.append(line).append('\n');
            }
        }
        assertThat(dropped).as("the benchmark's one Japanese line").isEqualTo(1);
        return kept.toString();
    }

    private static ImageResolver images() {
        byte[] landscape = resource("images/landscape.png");
        byte[] square = resource("images/square.png");
        return address -> address.contains("unsplash") ? Optional.of(landscape)
                : address.contains("GitHub-Mark") ? Optional.of(square) : Optional.empty();
    }

    private static byte[] resource(String name) {
        try (InputStream in = JapaneseUserFontTest.class.getResourceAsStream("/markdown/benchmark/" + name)) {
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

    /**
     * One painted glyph: its text, face (subset prefix removed), x, a y that grows down the
     * document (page number times 10,000 minus the baseline), and whether it was replaced.
     */
    private record Glyph(String text, String face, double x, double y, boolean noGlyph) {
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
                        glyphs.add(new Glyph(text == null ? "\uFFFD" : text, name.substring(name.indexOf('+') + 1),
                                matrix.getTranslateX(), 10_000.0 * getCurrentPageNo() - matrix.getTranslateY(),
                                noGlyph));
                    }
                    super.showGlyph(matrix, font, code, displacement);
                }
            };
            reader.writeText(document, new StringWriter());
        }
        return glyphs;
    }
}
