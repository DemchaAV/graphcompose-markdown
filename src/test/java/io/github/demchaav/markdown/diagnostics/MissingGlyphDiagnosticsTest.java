package io.github.demchaav.markdown.diagnostics;

import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.font.DefaultFonts;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.composer.UnsupportedMarkdownException;
import io.github.demchaav.markdown.extension.BundledFonts;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * The diagnostics of characters a document loses, checked against what the outputs really hold:
 * every expected {@code '?'} is counted in the PDF's content stream, and every removed character
 * is looked for in the PDF and in the DOCX.
 */
class MissingGlyphDiagnosticsTest {

    /** One page: a heading, body text, inline code, a code block and a table cell, all in Cyrillic or CJK. */
    private static final String PLACES = """
            # Заголовок

            Тело текста и `код` рядом.

            ```
            日本 code
            ```

            | Колонка | B |
            |---|---|
            | Ж | ok |
            """;

    private static final MarkdownTheme LIGHT = DefaultMarkdownTheme.light();

    /**
     * The default theme with the standard families registered as they are, without the bundled
     * fonts they fall back to in a PDF: Cyrillic stays {@code '?'} there, so one short document
     * puts a missing character in every place and face.
     */
    private static final MarkdownTheme NO_FALLBACK = MarkdownTheme.builder(LIGHT)
            .fontFamilies(DefaultFonts.standardFamilies())
            .build();

    @TempDir
    Path tmp;

    // ------------------------------------------------------------ what is reported, and where

    @Test
    void everyPlaceIsReportedInTheFaceThePdfDrawsWith() {
        MarkdownTheme withFooter = footer(NO_FALLBACK, "Отчёт {page}");
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(withFooter).render(PLACES);

        List<MarkdownDiagnostic> diagnostics = rendered.diagnostics();

        // the prediction is exactly what the PDF draws, face by face (one page, so the footer once)
        assertThat(predictedQuestionMarks(diagnostics)).isEqualTo(drawnQuestionMarks(rendered.toPdfBytes()));
        assertThat(glyph(diagnostics, 'З', "Helvetica-Bold").excerpt()).contains("Заголовок");
        assertThat(glyph(diagnostics, 'Т', "Helvetica").excerpt()).contains("Тело текста");
        assertThat(glyph(diagnostics, 'к', "Courier").excerpt()).isEqualTo("Тело текста и код рядом.");
        // a code block's spaces are non-breaking in the built document
        assertThat(glyph(diagnostics, '日', "Courier").excerpt()).isEqualTo("日本 code");
        assertThat(glyph(diagnostics, 'Ж', "Helvetica").excerpt()).isEqualTo("Ж");
        assertThat(glyph(diagnostics, 'К', "Helvetica-Bold").excerpt()).isEqualTo("Колонка");
        // footer text is checked as written, before the engine fills in its placeholders
        assertThat(glyph(diagnostics, 'О', "Helvetica").excerpt()).isEqualTo("Отчёт {page}");
        assertThat(glyph(diagnostics, 'т', "Helvetica").occurrences())
                .as("'т' twice in the body (текста) and twice in the footer (Отчёт)")
                .isEqualTo(4);
        assertThat(diagnostics).allSatisfy(d -> assertThat(d.line()).isEmpty());
    }

    @Test
    void aRealQuestionMarkAndSupportedTextGiveNoReport() {
        String markdown = "Is it ok? € “quotes” — … é ß © ™ • ± × ÷ ¼ and NBSP here\n\n`a?b`\n";
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(LIGHT).render(markdown);

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(drawnQuestionMarks(rendered.toPdfBytes()))
                .as("the two question marks the author typed are drawn")
                .isEqualTo(Map.of("Helvetica", 1, "Courier", 1));
    }

    @Test
    void aSpaceTheFontLacksIsReportedLikeAnyOtherCharacter() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(NO_FALLBACK).render("a b\n");

        assertThat(rendered.diagnostics()).singleElement()
                .isEqualTo(new MissingGlyph(0x2003, "Helvetica", 1, "a b"));
        assertThat(drawnQuestionMarks(rendered.toPdfBytes())).isEqualTo(Map.of("Helvetica", 1));
    }

    @Test
    void aRegisteredFontIsCheckedAgainstItsOwnCharacterMap() {
        MarkdownTheme jetBrains = BundledFonts.jetBrainsMonoCode(LIGHT);
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(jetBrains)
                .render("```\nЖук 日本 → ok\n```\n");

        List<MarkdownDiagnostic> diagnostics = rendered.diagnostics();

        // JetBrains Mono has Cyrillic and the arrow, but no CJK
        assertThat(diagnostics).extracting(d -> ((MissingGlyph) d).codePoint())
                .containsExactly((int) '日', (int) '本');
        assertThat(diagnostics).extracting(d -> ((MissingGlyph) d).font())
                .containsOnly("JetBrainsMono-Regular");
        assertThat(predictedQuestionMarks(diagnostics)).isEqualTo(drawnQuestionMarks(rendered.toPdfBytes()));
    }

    @Test
    void theBenchmarkPredictionMatchesThePdf() throws IOException {
        String benchmark = Files.readString(
                Path.of("src/test/resources/markdown/benchmark/rendering-benchmark.md"), StandardCharsets.UTF_8);
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(LIGHT).render(benchmark);

        // the benchmark's HTML, formulas and Mermaid come first, then its two remote images, which
        // the default resolver does not fetch; every other diagnostic is a glyph
        List<MarkdownDiagnostic> diagnostics = rendered.diagnostics().stream()
                .filter(d -> !(d instanceof UnsupportedContent || d instanceof UnavailableImage))
                .toList();

        assertThat(diagnostics).isNotEmpty().allMatch(d -> d instanceof MissingGlyph);
        assertThat(predictedQuestionMarks(diagnostics)).isEqualTo(drawnQuestionMarks(rendered.toPdfBytes()));
    }

    // ------------------------------------------------------------ removed characters

    @Test
    void removedCharactersAreReportedAndReallyMissingFromPdfAndDocx() throws IOException {
        String markdown = "pua[] bell[a\u0007b] unassigned[￿] again[]\n";
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(LIGHT).render(markdown);

        assertThat(rendered.diagnostics())
                .extracting(d -> ((RemovedCharacter) d).codePoint(), d -> ((RemovedCharacter) d).occurrences())
                .containsExactly(tuple(0xE000, 2), tuple(0x07, 1), tuple(0xFFFF, 1));
        // the excerpt is the paragraph's text around the first occurrence, across inline runs
        assertThat(((RemovedCharacter) rendered.diagnostics().get(1)).excerpt())
                .isEqualTo("pua[] bell[a\u0007b] unassigned[￿] aga");

        String pdfText = pdfText(rendered.toPdfBytes());
        assertThat(pdfText).contains("pua[]", "bell[ab]", "unassigned[]");
        String docx = docxXml(rendered.toDocxBytes());
        assertThat(docx).contains("<w:t>[]</w:t>", "<w:t>[ab]</w:t>").doesNotContain("", "￿", "\u0007");
    }

    @Test
    void aTabInTextOrInlineCodeIsASpaceSoNeitherReportedNorMissing() throws IOException {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(LIGHT).render("tab[a\tb] `code\tspan`\n");

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).contains("tab[a b] code span");
        String docx = docxXml(rendered.toDocxBytes());
        assertThat(docx).doesNotContain("\t");
        // the code span's chip splits it into runs: read the text the runs hold together
        assertThat(docx.replaceAll("<[^>]+>", "")).contains("tab[a b] code span");
    }

    @Test
    void aTabInARawHtmlBlockIsStillRemovedAndReported() {
        // the block is shown as its source, which the mapper does not touch, so the tab reaches
        // the output and is dropped there, as RemovedCharacter's Javadoc says
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(LIGHT).render("<div>a\tb</div>\n");

        assertThat(rendered.diagnostics()).filteredOn(d -> d instanceof RemovedCharacter)
                .extracting(d -> ((RemovedCharacter) d).codePoint())
                .containsExactly((int) '\t');
    }

    @Test
    void invisibleFormatCharactersAndLineBreaksAreNotReported() {
        String markdown = "soft­hyphen zero​width bom﻿here join‍here\nnext line  \nhard break\n";
        assertThat(MarkdownComposer.create(LIGHT).render(markdown).diagnostics()).isEmpty();
    }

    @Test
    void aTabInACodeBlockIsKeptAsSpacesAndNotReported() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(LIGHT).render("```\nx\ty\n```\n");
        assertThat(rendered.diagnostics()).isEmpty();
    }

    @Test
    void theFooterDrawsAQuestionMarkForAPrivateUseCharacterInsteadOfRemovingIt() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(footer("LR")).render("Body\n");

        assertThat(rendered.diagnostics()).singleElement()
                .isEqualTo(new MissingGlyph(0xE000, "Helvetica", 1, "LR"));
        assertThat(drawnQuestionMarks(rendered.toPdfBytes())).isEqualTo(Map.of("Helvetica", 1));
    }

    @Test
    void theFooterDropsDirectionAndJoinControlsWithoutAQuestionMark() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(footer("L‎M‍R‫x⁦y"))
                .render("Body\n");

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(drawnQuestionMarks(rendered.toPdfBytes())).isEmpty();
    }

    // ------------------------------------------------------------ no layout, no logging, no shared state

    @Test
    void theCheckDependsOnNoLoggingBindingAndReportsAgainInTheSameJvm() {
        // The engine logs a missing glyph once per JVM; this test class path has no SLF4J binding.
        assertThat(LoggerFactory.getILoggerFactory().getClass().getSimpleName()).isEqualTo("NOPLoggerFactory");

        List<MarkdownDiagnostic> first = MarkdownComposer.create(LIGHT).render(PLACES).diagnostics();
        MarkdownComposer.create(LIGHT).render(PLACES).toPdfBytes();
        List<MarkdownDiagnostic> second = MarkdownComposer.create(LIGHT).render(PLACES).diagnostics();

        assertThat(first).isNotEmpty().isEqualTo(second);
    }

    @Test
    void parallelRendersInOneJvmReportTheSame() throws Exception {
        List<MarkdownDiagnostic> expected = MarkdownComposer.create(LIGHT).render(PLACES).diagnostics();
        MarkdownComposer.Rendered shared = MarkdownComposer.create(LIGHT).render(PLACES);
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Future<List<MarkdownDiagnostic>>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                boolean useShared = i % 2 == 0;
                Callable<List<MarkdownDiagnostic>> task = () -> {
                    MarkdownComposer.Rendered rendered = useShared
                            ? shared : MarkdownComposer.create(LIGHT).render(PLACES);
                    rendered.toPdfBytes();
                    return rendered.diagnostics();
                };
                results.add(pool.submit(task));
            }
            for (Future<List<MarkdownDiagnostic>> result : results) {
                assertThat(result.get()).isEqualTo(expected);
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(shared.diagnostics()).isSameAs(shared.diagnostics());
    }

    // ------------------------------------------------------------ strict mode

    @Test
    void strictPdfAndImageOutputRefuseBeforeWritingAnything() {
        MarkdownComposer strict = MarkdownComposer.builder().theme(LIGHT).strictMode(true).build();
        MarkdownComposer.Rendered rendered = strict.render(PLACES);
        Path pdf = tmp.resolve("out.pdf");
        ByteArrayOutputStream stream = new ByteArrayOutputStream();

        assertThatThrownBy(rendered::toPdfBytes).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> rendered.writePdf(pdf)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> rendered.writePdf(stream)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> rendered.toImages(72)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> rendered.toImage(0, 72)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThat(pdf).doesNotExist();
        assertThat(stream.size()).isZero();

        assertThatThrownBy(rendered::toPdfBytes)
                .isInstanceOf(UnsupportedMarkdownException.class)
                .satisfies(e -> assertThat(((MarkdownDiagnosticsException) e).diagnostics())
                        .isEqualTo(rendered.diagnostics()))
                .hasMessageStartingWith("strict mode: " + rendered.diagnostics().size() + " problems");
    }

    @Test
    void strictDocxKeepsCharactersThePdfFontLacksButRefusesRemovedOnes() throws IOException {
        MarkdownComposer strict = MarkdownComposer.builder().theme(LIGHT).strictMode(true).build();

        String docx = docxXml(strict.render("Привет 日本\n").toDocxBytes());
        assertThat(docx).contains("Привет 日本");

        MarkdownComposer.Rendered removed = strict.render("Привет []\n");
        Path out = tmp.resolve("out.docx");
        assertThatThrownBy(() -> removed.writeDocx(out))
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> assertThat(e.diagnostics())
                        .containsExactly(new RemovedCharacter(0xE000, 1, "Привет []")));
        assertThat(out).doesNotExist();
        assertThatThrownBy(removed::toDocxBytes).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> removed.writeDocx(new ByteArrayOutputStream()))
                .isInstanceOf(MarkdownDiagnosticsException.class);
    }

    @Test
    void strictModeAcceptsADocumentThatLosesNothing() {
        MarkdownComposer strict = MarkdownComposer.builder().theme(LIGHT).strictMode(true).build();
        MarkdownComposer.Rendered rendered = strict.render("Plain text? Yes — “fine”.\n");

        assertThat(rendered.toPdfBytes()).isNotEmpty();
        assertThat(rendered.toImages(36)).hasSize(1);
        assertThat(rendered.diagnostics()).isEmpty();
    }

    @Test
    void normalModeWritesEveryOutputAsBefore() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(NO_FALLBACK).render("Привет []\n");

        assertThat(rendered.toPdfBytes()).isNotEmpty();
        assertThat(rendered.toImage(0, 36)).isNotNull();
        assertThat(rendered.toDocxBytes()).isNotEmpty();
        assertThat(rendered.diagnostics()).hasSize(7);
    }

    @Test
    void strictUnsupportedMarkdownIsRefusedByRenderBeforeAnyCharacterIsChecked() {
        MarkdownComposer strict = MarkdownComposer.builder().theme(LIGHT).strictMode(true).build();

        // render() refuses the HTML; the Cyrillic is only checked by an output, which never runs
        assertThatThrownBy(() -> strict.render("<div>raw</div>\n\nПривет\n"))
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> assertThat(e.diagnostics())
                        .containsExactly(new UnsupportedContent(UnsupportedKind.HTML_BLOCK, "<div>raw</div>\n",
                                java.util.OptionalInt.of(1))))
                .hasMessage("strict mode: 1 problem\nline 1: unsupported block HTML kept as text: \"<div>raw</div>\"");
    }

    // ------------------------------------------------------------ helpers

    private static MarkdownTheme footer(String left) {
        return footer(LIGHT, left);
    }

    private static MarkdownTheme footer(MarkdownTheme base, String left) {
        return MarkdownTheme.builder(base).tokens(base.tokens().withFooter(
                new FooterTokens(true, left, "", "", 9.0, DocumentColor.rgb(120, 120, 120), true))).build();
    }

    private static MissingGlyph glyph(List<MarkdownDiagnostic> diagnostics, int codePoint, String font) {
        return diagnostics.stream()
                .filter(d -> d instanceof MissingGlyph g && g.codePoint() == codePoint && g.font().equals(font))
                .map(MissingGlyph.class::cast)
                .findFirst()
                .orElseThrow(() -> new AssertionError("no diagnostic for " + Character.toString(codePoint)
                        + " in " + font + ": " + diagnostics));
    }

    /** The '?' the diagnostics predict, per font. */
    private static Map<String, Integer> predictedQuestionMarks(List<MarkdownDiagnostic> diagnostics) {
        Map<String, Integer> perFont = new TreeMap<>();
        for (MarkdownDiagnostic d : diagnostics) {
            if (d instanceof MissingGlyph g) {
                perFont.merge(g.font(), g.occurrences(), Integer::sum);
            }
        }
        return perFont;
    }

    /** The '?' glyphs the PDF's content streams really draw, per font. */
    static Map<String, Integer> drawnQuestionMarks(byte[] pdf) {
        Map<String, Integer> perFont = new TreeMap<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement) throws IOException {
                    if ("?".equals(font.toUnicode(code))) {
                        String name = font.getName();
                        perFont.merge(name.length() > 7 && name.charAt(6) == '+' ? name.substring(7) : name,
                                1, Integer::sum);
                    }
                    super.showGlyph(matrix, font, code, displacement);
                }
            }.getText(document);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return perFont;
    }

    private static String pdfText(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        }
    }

    private static String docxXml(byte[] docx) throws IOException {
        StringBuilder xml = new StringBuilder();
        try (InputStream in = new ByteArrayInputStream(docx); ZipInputStream zip = new ZipInputStream(in)) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    xml.append(new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return xml.toString();
    }
}
