package io.github.demchaav.markdown.fonts;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.AcademicTheme;
import io.github.demchaav.markdown.theme.packs.BusinessReportTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import io.github.demchaav.markdown.theme.packs.GitHubTheme;
import io.github.demchaav.markdown.theme.packs.MinimalTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType3Font;
import org.apache.pdfbox.pdmodel.graphics.PDXObject;
import org.apache.pdfbox.pdmodel.graphics.form.PDFormXObject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * With the embedded-fonts theme, no PDF or DOCX names a font the theme does not use: no page
 * lists a base-14 font resource, and no DOCX run, paragraph mark, style or font table entry
 * names one. A font named there but not embedded is drawn by whatever the reader substitutes.
 *
 * <p>The benchmark is checked whole; each place that used to name the engine's default font
 * (Helvetica 14) is also checked on its own minimal input: a paragraph, heading, table cell or
 * footnote that ends in inline code (its DOCX paragraph mark), an alert's icon spacer, a table's
 * cells (a PDF font resource) and the single space an empty document is drawn with.</p>
 *
 * <p>A Type 3 font names no face: its glyphs are procedures in the PDF itself. The engine
 * writes one, with empty glyphs, to carry the text of icons and vector emoji, so it passes.</p>
 *
 * <p>The other ready themes use base-14 fonts by design; their fonts are only listed in the
 * test output.</p>
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ForeignFontTest {

    private static final String BENCHMARK_SHA256 =
            "f5440607cee15639d509e4a32d80b4fbd46cb30a576c02df7e5c877a49947cd3";
    private static final String LANDSCAPE_URL =
            "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=800&q=80";
    private static final String SQUARE_URL =
            "https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png";

    /**
     * The PDF base-font prefixes and DOCX family names the embedded-fonts theme draws with: Amiri
     * is the fallback of its text and code fonts, used where the text holds Arabic.
     */
    private static final List<String> PDF_FACES = List.of("FiraSans-", "JetBrainsMono-", "Amiri-");
    private static final Set<String> DOCX_FAMILIES = Set.of("Fira Sans", "JetBrains Mono", "Amiri");
    /** How the scan lists a Type 3 font, which has no base name. */
    private static final String TYPE3 = "Type3:";

    private static final Pattern RUN_FONTS = Pattern.compile("<w:rFonts\\b([^>]*)/?>");
    /** A font named directly, or through the document theme (listed as {@code theme:<slot>}). */
    private static final Pattern FONT_ATTRIBUTE =
            Pattern.compile("w:(?:ascii|hAnsi|cs|eastAsia)(Theme|theme)?=\"([^\"]+)\"");
    private static final Pattern TABLE_FONT = Pattern.compile("<w:font w:name=\"([^\"]+)\"");
    private static final Pattern PARAGRAPH_PROPERTIES = Pattern.compile("<w:pPr>(.*?)</w:pPr>", Pattern.DOTALL);
    private static final Pattern MARK = Pattern.compile("<w:rPr>(.*?)</w:rPr>", Pattern.DOTALL);

    private final Map<String, Output> renders = new HashMap<>();

    // ------------------------------------------------------------------ the benchmark

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void benchmarkPdfListsOnlyTheThemesFonts(String variant) throws Exception {
        Set<String> fonts = benchmark(variant).pdfFonts();
        assertThat(fonts).as("the benchmark's PDF font resources").isNotEmpty();
        assertThat(foreignPdf(fonts)).as("PDF font resources the theme does not use").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void benchmarkDocxNamesOnlyTheThemesFonts(String variant) throws Exception {
        Output output = benchmark(variant);
        assertThat(output.docxFonts()).as("the benchmark's DOCX fonts").containsAll(DOCX_FAMILIES);
        assertThat(foreignDocx(output.docxFonts())).as("DOCX fonts the theme does not use").isEmpty();
    }

    // ------------------------------------------------------------------ each place on its own

    @ParameterizedTest
    @ValueSource(strings = {
            "Ends in `code`\n",
            "# Heading ends in `code`\n",
            "| A |\n|---|\n| ends in `code` |\n",
            "> Quote ends in `code`\n",
            "Cited[^1].\n\n[^1]: Note ends in `code`\n",
            "Cited[^1].\n\n[^1]:\n    ```\n    x\n    ```\n\n    Later paragraph ends in `code`\n"})
    void markOfTextEndingInCodeIsInTheThemesFont(String markdown) throws Exception {
        Output output = render(EmbeddedFontsTheme.light(), markdown);
        List<String> marks = marks(output.part("word/document.xml"));
        // the mark after inline code has a style of its own; a mark that names no font is in the
        // document's default font, which the styles name
        assertThat(marks).as("styled paragraph marks").isNotEmpty();
        for (String mark : marks) {
            assertThat(fontsIn(mark)).as("the mark " + mark).allMatch(DOCX_FAMILIES::contains);
        }
        assertThat(foreignDocx(output.docxFonts())).isEmpty();
        assertThat(foreignPdf(output.pdfFonts())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"NOTE", "TIP", "IMPORTANT", "WARNING", "CAUTION"})
    void alertIconSpacerIsInTheThemesFont(String type) throws Exception {
        Output output = render(EmbeddedFontsTheme.light(), "> [!" + type + "]\n> Body.\n");
        assertThat(output.part("word/document.xml")).as("the icon is drawn").contains("<w:drawing>");
        assertThat(foreignDocx(output.docxFonts())).as("DOCX fonts").isEmpty();
        assertThat(foreignPdf(output.pdfFonts())).as("PDF font resources").isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "| FIRST | x |\n|---|---|\n",
            "| FIRST | x |\n|:---:|---:|\n| a | **b** |\n| | `c` |\n"})
    void tableCellsListNoDefaultFont(String markdown) throws Exception {
        Output output = render(EmbeddedFontsTheme.light(), markdown);
        assertThat(output.pdfFonts()).as("the table's PDF font resources").isNotEmpty();
        assertThat(foreignPdf(output.pdfFonts())).as("PDF font resources the theme does not use").isEmpty();
        assertThat(foreignDocx(output.docxFonts())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n\n   \n"})
    void emptyDocumentIsInTheThemesFont(String markdown) throws Exception {
        Output output = render(EmbeddedFontsTheme.light(), markdown);
        // the empty document is one paragraph holding a space, which names the body font
        assertThat(output.part("word/document.xml")).contains("<w:t xml:space=\"preserve\"> </w:t>");
        assertThat(output.docxFonts()).as("DOCX fonts").containsExactly("Fira Sans");
        assertThat(foreignPdf(output.pdfFonts())).as("PDF font resources the theme does not use").isEmpty();
    }

    // ------------------------------------------------------------------ the default theme

    @ParameterizedTest
    @ValueSource(strings = {"Ends in `code`\n", "# Heading ends in `code`\n", "> Quote ends in `code`\n"})
    void defaultThemeKeepsTheEnginesMark(String markdown) throws Exception {
        // the own style of the default theme's text is the engine's default style: no font of its
        // own, 14 pt, black, as the mark after inline code always was
        Output output = render(DefaultMarkdownTheme.light(), markdown);
        assertThat(marks(output.part("word/document.xml")))
                .containsExactly("<w:color w:val=\"000000\"/><w:sz w:val=\"28\"/><w:szCs w:val=\"28\"/>");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\n\n   \n"})
    void defaultThemeKeepsTheEmptyDocumentsSpaceUnstyled(String markdown) throws Exception {
        // the own style of the default theme's text is the engine's default style, so the space
        // carries no run properties and its line keeps the engine's 14 pt height, as before
        Output output = render(DefaultMarkdownTheme.light(), markdown);
        assertThat(output.part("word/document.xml")).contains("<w:p><w:pPr><w:spacing w:lineRule=\"exact\""
                + " w:line=\"259\"/><w:jc w:val=\"left\"/></w:pPr><w:r><w:t xml:space=\"preserve\"> </w:t></w:r></w:p>");
    }

    @Test
    void defaultThemeKeepsTheEnginesMarkOnANote() throws Exception {
        // the citing paragraph and the "Notes" title have marks of their own text style; the note
        // ending in inline code comes last and keeps the engine's mark
        Output output = render(DefaultMarkdownTheme.light(), "Cited[^1].\n\n[^1]: Note ends in `code`\n");
        List<String> marks = marks(output.part("word/document.xml"));
        assertThat(marks).hasSize(3);
        assertThat(marks.get(2)).isEqualTo("<w:color w:val=\"000000\"/><w:sz w:val=\"28\"/><w:szCs w:val=\"28\"/>");
        assertThat(marks).allSatisfy(mark -> assertThat(fontsIn(mark)).as("the mark " + mark).isEmpty());
    }

    // ------------------------------------------------------------------ the scan itself

    @Test
    void scanFindsAFontTheThemeDoesNotUse() throws Exception {
        // the default theme draws in base-14 fonts: the scan must see them
        Output output = render(DefaultMarkdownTheme.light(),
                "Text `code`\n\n| A |\n|---|\n| b |\n");
        assertThat(foreignPdf(output.pdfFonts())).contains("Helvetica", "Courier");
        assertThat(foreignDocx(output.docxFonts())).contains("Helvetica", "Courier");
    }

    // ------------------------------------------------------------------ the other ready themes

    @Test
    void listsTheFontsOfTheOtherReadyThemes() throws Exception {
        Map<String, Supplier<MarkdownTheme>> themes = new LinkedHashMap<>();
        themes.put("GitHubTheme.light", GitHubTheme::light);
        themes.put("GitHubTheme.dark", GitHubTheme::dark);
        themes.put("AcademicTheme.light", AcademicTheme::light);
        themes.put("BusinessReportTheme.light", BusinessReportTheme::light);
        themes.put("MinimalTheme.light", MinimalTheme::light);
        for (Map.Entry<String, Supplier<MarkdownTheme>> theme : themes.entrySet()) {
            Output output = render(theme.getValue().get(), benchmarkText());
            // a report, not a rule: these themes use base-14 fonts by design
            System.out.println("[fonts] " + theme.getKey() + " PDF " + output.pdfFonts()
                    + " DOCX " + output.docxFonts());
            assertThat(output.pdfFonts()).isNotEmpty();
        }
    }

    // ------------------------------------------------------------------ scanning

    /** The fonts that name a face the theme does not use; a Type 3 font names none. */
    private static Set<String> foreignPdf(Set<String> fonts) {
        Set<String> foreign = new TreeSet<>();
        for (String font : fonts) {
            if (!font.startsWith(TYPE3) && PDF_FACES.stream().noneMatch(font::startsWith)) {
                foreign.add(font);
            }
        }
        return foreign;
    }

    private static Set<String> foreignDocx(Set<String> fonts) {
        Set<String> foreign = new TreeSet<>(fonts);
        foreign.removeAll(DOCX_FAMILIES);
        return foreign;
    }

    /** The run properties of every styled paragraph mark ({@code w:pPr/w:rPr}). */
    private static List<String> marks(String document) {
        // paragraph properties do not nest, and their only run properties are the mark's
        List<String> marks = new ArrayList<>();
        Matcher properties = PARAGRAPH_PROPERTIES.matcher(document);
        while (properties.find()) {
            Matcher mark = MARK.matcher(properties.group(1));
            if (mark.find()) {
                marks.add(mark.group(1));
            }
        }
        return marks;
    }

    private static Set<String> fontsIn(String xml) {
        Set<String> fonts = new TreeSet<>();
        Matcher runFonts = RUN_FONTS.matcher(xml);
        while (runFonts.find()) {
            Matcher attribute = FONT_ATTRIBUTE.matcher(runFonts.group(1));
            while (attribute.find()) {
                fonts.add(attribute.group(1) == null ? attribute.group(2) : "theme:" + attribute.group(2));
            }
        }
        return fonts;
    }

    /** Every font a DOCX names: in runs, marks and styles of every XML part, and in its font table. */
    private static Set<String> docxFonts(Map<String, byte[]> parts) {
        Set<String> fonts = new TreeSet<>();
        for (Map.Entry<String, byte[]> part : parts.entrySet()) {
            if (part.getKey().endsWith(".xml")) {
                String xml = new String(part.getValue(), StandardCharsets.UTF_8);
                fonts.addAll(fontsIn(xml));
                if (part.getKey().equals("word/fontTable.xml")) {
                    Matcher entry = TABLE_FONT.matcher(xml);
                    while (entry.find()) {
                        fonts.add(entry.group(1));
                    }
                }
            }
        }
        return fonts;
    }

    /** Every font resource of every page and of the forms it draws, without the subset prefix. */
    private static Set<String> pdfFonts(byte[] pdf) throws IOException {
        Set<String> fonts = new TreeSet<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            Map<PDResources, Boolean> seen = new IdentityHashMap<>();
            for (PDPage page : document.getPages()) {
                collect(page.getResources(), fonts, seen);
            }
        }
        return fonts;
    }

    private static void collect(PDResources resources, Set<String> fonts, Map<PDResources, Boolean> seen)
            throws IOException {
        if (resources == null || seen.put(resources, Boolean.TRUE) != null) {
            return;
        }
        for (COSName name : resources.getFontNames()) {
            PDFont font = resources.getFont(name);
            String base = font.getName();
            fonts.add(font instanceof PDType3Font ? TYPE3 + name.getName()
                    : base.substring(base.indexOf('+') + 1));
        }
        for (COSName name : resources.getXObjectNames()) {
            PDXObject object = resources.getXObject(name);
            if (object instanceof PDFormXObject form) {
                collect(form.getResources(), fonts, seen);
            }
        }
    }

    // ------------------------------------------------------------------ rendering

    private record Output(Set<String> pdfFonts, Set<String> docxFonts, Map<String, byte[]> docx) {
        String part(String name) {
            return new String(docx.get(name), StandardCharsets.UTF_8);
        }
    }

    private Output benchmark(String variant) throws Exception {
        Output cached = renders.get(variant);
        if (cached == null) {
            cached = render(variant.equals("dark") ? EmbeddedFontsTheme.dark() : EmbeddedFontsTheme.light(),
                    benchmarkText());
            renders.put(variant, cached);
        }
        return cached;
    }

    private static Output render(MarkdownTheme base, String markdown) throws Exception {
        MarkdownTheme theme = MarkdownTheme.builder(base).imageResolver(images()).build();
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render(markdown);
        Map<String, byte[]> parts = unzip(rendered.toDocxBytes());
        return new Output(pdfFonts(rendered.toPdfBytes()), docxFonts(parts), parts);
    }

    private static String benchmarkText() throws Exception {
        byte[] bytes = resource("rendering-benchmark.md");
        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)))
                .as("the benchmark is used unchanged")
                .isEqualTo(BENCHMARK_SHA256);
        return new String(bytes, StandardCharsets.UTF_8);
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
        try (InputStream in = ForeignFontTest.class.getResourceAsStream("/markdown/benchmark/" + name)) {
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
}
