package io.github.demchaav.markdown.composer;

import com.demcha.compose.GraphCompose;
import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.style.DocumentTextStyle;
import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontFamilyDefinition.FontBinarySource;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.composer.TextCoverage.Cmap;
import io.github.demchaav.markdown.composer.TextCoverage.FontCmaps;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import org.apache.fontbox.ttf.CmapSubtable;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The missing-character check reads each registered font file once per process: it keeps the
 * font's name and Unicode character map, keyed by the source's description as the engine keys
 * its parsed fonts, and answers from the map what a {@link PDType0Font} loaded from the file
 * would answer.
 */
class TextCoverageFontCacheTest {

    private static final MarkdownTheme LIGHT = DefaultMarkdownTheme.light();

    /** Latin, Cyrillic and Arabic that the light theme's chain draws, and kanji it does not. */
    private static final String MIXED = "# Заголовок\n\nЖук, مرحبا, 日本語, Ελλάδα, ₴ → ✓\n\n"
            + "**Жирный** *курсив* `код Ж 日`\n\n| a | б |\n|---|---|\n| ق | 中 |\n";

    // ---------------------------------------------------------------- parsed once

    // reads the process-wide counter: this suite runs its tests one at a time
    @Test
    void aSecondRenderParsesNoFontFile() {
        List<MarkdownDiagnostic> first = MarkdownComposer.create(LIGHT).render(MIXED).diagnostics();
        assertThat(FontCmaps.SHARED.contains(regular(FontName.FIRA_SANS).description())).isTrue();
        assertThat(FontCmaps.SHARED.contains(regular(FontName.AMIRI).description())).isTrue();
        int parses = FontCmaps.SHARED.parses();

        List<MarkdownDiagnostic> second = MarkdownComposer.create(LIGHT).render(MIXED).diagnostics();

        assertThat(FontCmaps.SHARED.parses()).isEqualTo(parses);
        assertThat(second).isEqualTo(first).isNotEmpty();
    }

    // ---------------------------------------------------------------- same answers

    @Test
    void everyBundledFaceAnswersAsItsPdfFontEncodes() throws IOException {
        Map<String, FontBinarySource> sources = new LinkedHashMap<>();
        List<FontFamilyDefinition> families = new ArrayList<>(DefaultFonts.bundledFamilies());
        families.addAll(EmbeddedFontsTheme.light().fontFamilies());
        for (FontFamilyDefinition family : families) {
            family.fontSourceSet().ifPresent(set -> {
                for (FontBinarySource source : List.of(set.regular(), set.bold(), set.italic(), set.boldItalic())) {
                    sources.putIfAbsent(source.description(), source);
                }
            });
        }
        assertThat(sources).hasSizeGreaterThan(50);
        FontCmaps cmaps = new FontCmaps(Integer.MAX_VALUE);
        int drawn = 0;
        int missing = 0;
        for (FontBinarySource source : sources.values()) {
            Reference expected = Reference.of(source);
            Cmap cmap = cmaps.get(source);
            assertThat(cmap.name()).as(source.description()).isEqualTo(expected.name);
            assertThat(answers(cmap)).as(source.description()).isEqualTo(expected.encodable);
            drawn += expected.encodable.cardinality();
            missing += SAMPLE.length - expected.encodable.cardinality();
        }
        assertThat(drawn).isPositive();
        assertThat(missing).isPositive();
    }

    @Test
    void aUserFontFromAFileAnswersAsItsPdfFontEncodes(@TempDir Path dir) throws IOException {
        FontBinarySource user = userFont(dir, "user.ttf", bytes(regular(FontName.GOTHIC_A1)));

        Reference expected = Reference.of(user);
        Cmap cmap = new FontCmaps(FontCmaps.MAX_ENTRIES).get(user);

        assertThat(cmap.name()).isEqualTo(expected.name);
        assertThat(answers(cmap)).isEqualTo(expected.encodable);
        assertThat(expected.encodable.cardinality()).isPositive();
    }

    @Test
    void aFontWithASymbolCharacterMapAnswersAsItsPdfFontEncodes() throws IOException {
        // the Windows symbol subtable (3, 0) is the last one PDFBox takes for Unicode
        byte[] symbol = withCmapIds(bytes(regular(FontName.FIRA_SANS)), 3, 0);
        FontBinarySource source = memory("symbol-cmap", symbol);

        Reference expected = Reference.of(source);
        Cmap cmap = new FontCmaps(FontCmaps.MAX_ENTRIES).get(source);

        assertThat(((CmapSubtable) cmap.lookup()).getPlatformEncodingId()).isEqualTo(0);
        assertThat(answers(cmap)).isEqualTo(expected.encodable);
        assertThat(expected.encodable.cardinality()).isPositive();
    }

    @Test
    void aFontWithoutAUnicodeCharacterMapFailsAsItsPdfFontDoes() throws IOException {
        byte[] fira = bytes(regular(FontName.FIRA_SANS));
        // only a Macintosh subtable (1, 0), which PDFBox does not take for Unicode
        FontBinarySource macOnly = memory("mac-cmap", withCmapIds(fira, 1, 0));
        // no cmap table at all
        FontBinarySource none = memory("no-cmap", withTableRenamed(fira, "cmap", "cmaX"));
        FontCmaps cmaps = new FontCmaps(FontCmaps.MAX_ENTRIES);

        for (FontBinarySource source : List.of(macOnly, none)) {
            assertThatThrownBy(() -> Reference.of(source)).as(source.description()).isInstanceOf(IOException.class);
            assertThatThrownBy(() -> cmaps.get(source)).as(source.description()).isInstanceOf(IOException.class);
        }
        assertThat(cmaps.size()).isZero();
    }

    // ---------------------------------------------------------------- failures

    @Test
    void aFontThatCannotBeOpenedIsNotKept() throws IOException {
        FontCmaps cmaps = new FontCmaps(FontCmaps.MAX_ENTRIES);
        FontBinarySource gone = source("gone", () -> {
            throw new IOException("no such font");
        });
        FontBinarySource damaged = memory("damaged", "not a font".getBytes(StandardCharsets.US_ASCII));

        assertThatThrownBy(() -> cmaps.get(gone)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> cmaps.get(damaged)).isInstanceOf(IOException.class);
        assertThatThrownBy(() -> cmaps.get(gone)).isInstanceOf(IOException.class);
        assertThat(cmaps.parses()).isEqualTo(3);
        assertThat(cmaps.size()).isZero();

        Cmap fira = cmaps.get(regular(FontName.FIRA_SANS));
        assertThat(fira.canEncode('Ж')).isTrue();
        assertThat(cmaps.size()).isOne();
        assertThat(cmaps.contains("gone")).isFalse();
        assertThat(cmaps.contains("damaged")).isFalse();
    }

    @Test
    void textInAFaceThatCannotBeOpenedIsNotCheckedAndTheFaceIsNotKept(@TempDir Path dir) throws IOException {
        Path missing = dir.resolve("missing.ttf");
        FontFamilyDefinition gone = FontFamilyDefinition.files("GoneFont", missing).build();
        FontFamilyDefinition user = FontFamilyDefinition.files("UserFont",
                write(dir, "user.ttf", bytes(regular(FontName.FIRA_SANS)))).build();
        MarkdownTheme theme = MarkdownTheme.builder(LIGHT).fontFamily(gone).fontFamily(user).build();
        String expectedName = Reference.of(user.fontSourceSet().orElseThrow().regular()).name;

        List<MarkdownDiagnostic> inGone = check(theme, "GoneFont", "Жук 日");
        List<MarkdownDiagnostic> inUser = check(theme, "UserFont", "Жук 日");

        assertThat(inGone).isEmpty();
        assertThat(FontCmaps.SHARED.contains(gone.fontSourceSet().orElseThrow().regular().description())).isFalse();
        assertThat(inUser).singleElement().isInstanceOfSatisfying(MissingGlyph.class, glyph -> {
            assertThat(glyph.codePoint()).isEqualTo('日');
            assertThat(glyph.font()).isEqualTo(expectedName);
        });
    }

    // ---------------------------------------------------------------- the key and the bound

    @Test
    void twoFilesAreTwoEntriesAndOneDescriptionIsOneFont(@TempDir Path dir) throws IOException {
        FontCmaps cmaps = new FontCmaps(FontCmaps.MAX_ENTRIES);
        byte[] fira = bytes(regular(FontName.FIRA_SANS));
        byte[] amiri = bytes(regular(FontName.AMIRI));
        FontBinarySource firaFile = userFont(dir, "a.ttf", fira);
        FontBinarySource amiriFile = userFont(dir, "b.ttf", amiri);

        assertThat(cmaps.get(firaFile).canEncode('Ж')).isTrue();
        assertThat(cmaps.get(amiriFile).canEncode('ق')).isTrue();
        assertThat(cmaps.size()).isEqualTo(2);

        // a user's source may give two fonts one description: the first one read answers for both,
        // as the first one parsed is drawn for both by the engine, which keys its fonts the same way
        Cmap first = cmaps.get(memory("shared", fira));
        Cmap second = cmaps.get(memory("shared", amiri));
        assertThat(second).isSameAs(first);
        assertThat(cmaps.size()).isEqualTo(3);
    }

    @Test
    void theCacheKeepsTheMostRecentlyUsedFonts() throws IOException {
        FontCmaps cmaps = new FontCmaps(FontCmaps.MAX_ENTRIES);
        byte[] fira = bytes(regular(FontName.FIRA_SANS));
        for (int i = 0; i < FontCmaps.MAX_ENTRIES; i++) {
            cmaps.get(memory("font-" + i, fira));
        }
        cmaps.get(memory("font-0", fira)); // used again: font-1 is now the eldest
        cmaps.get(memory("font-" + FontCmaps.MAX_ENTRIES, fira));

        assertThat(cmaps.size()).isEqualTo(FontCmaps.MAX_ENTRIES);
        assertThat(cmaps.contains("font-0")).isTrue();
        assertThat(cmaps.contains("font-1")).isFalse();
        assertThat(cmaps.contains("font-" + FontCmaps.MAX_ENTRIES)).isTrue();
        assertThat(cmaps.parses()).isEqualTo(FontCmaps.MAX_ENTRIES + 1);
    }

    // ---------------------------------------------------------------- threads

    // the fonts are usually in the shared cache already: the race on a miss is tested below
    @Test
    void threadsRenderingAtOnceGetTheSerialDiagnostics() throws Exception {
        List<MarkdownDiagnostic> serial = MarkdownComposer.create(LIGHT).render(MIXED).diagnostics();
        int threads = 8;
        CyclicBarrier start = new CyclicBarrier(threads);
        List<Callable<List<MarkdownDiagnostic>>> renders = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            renders.add(() -> {
                start.await(30, TimeUnit.SECONDS);
                return MarkdownComposer.create(LIGHT).render(MIXED).diagnostics();
            });
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            for (Future<List<MarkdownDiagnostic>> result : pool.invokeAll(renders, 120, TimeUnit.SECONDS)) {
                assertThat(result.get()).isEqualTo(serial);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void threadsMissingTheSameFontsAtOnceKeepOneEntryPerFont() throws Exception {
        FontCmaps cmaps = new FontCmaps(FontCmaps.MAX_ENTRIES);
        List<FontBinarySource> faces = List.of(regular(FontName.FIRA_SANS), regular(FontName.AMIRI),
                regular(FontName.GOTHIC_A1));
        int threads = 8;
        CyclicBarrier start = new CyclicBarrier(threads);
        List<Callable<List<Cmap>>> tasks = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            tasks.add(() -> {
                start.await(30, TimeUnit.SECONDS);
                List<Cmap> got = new ArrayList<>();
                for (FontBinarySource face : faces) {
                    got.add(cmaps.get(face));
                }
                return got;
            });
        }
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Cmap> first = null;
            for (Future<List<Cmap>> result : pool.invokeAll(tasks, 120, TimeUnit.SECONDS)) {
                List<Cmap> got = result.get();
                if (first == null) {
                    first = got;
                }
                for (int i = 0; i < faces.size(); i++) {
                    assertThat(got.get(i)).isSameAs(first.get(i));
                }
            }
        } finally {
            pool.shutdownNow();
        }
        assertThat(cmaps.size()).isEqualTo(faces.size());
    }

    @Test
    void aSlowFontDoesNotHoldUpOtherFonts() throws Exception {
        FontCmaps cmaps = new FontCmaps(FontCmaps.MAX_ENTRIES);
        byte[] amiri = bytes(regular(FontName.AMIRI));
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        FontBinarySource slow = source("slow", () -> {
            reading.countDown();
            if (!release.await(60, TimeUnit.SECONDS)) {
                throw new IOException("never released");
            }
            return new ByteArrayInputStream(amiri);
        });
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<Cmap> slowOne = pool.submit(() -> cmaps.get(slow));
            assertThat(reading.await(30, TimeUnit.SECONDS)).isTrue();

            Future<Cmap> other = pool.submit(() -> cmaps.get(regular(FontName.FIRA_SANS)));

            assertThat(other.get(30, TimeUnit.SECONDS).canEncode('Ж')).isTrue();
            assertThat(slowOne.isDone()).isFalse();
            release.countDown();
            assertThat(slowOne.get(30, TimeUnit.SECONDS).canEncode('ق')).isTrue();
        } finally {
            release.countDown();
            pool.shutdownNow();
        }
        assertThat(cmaps.size()).isEqualTo(2);
    }

    // ---------------------------------------------------------------- helpers

    /** Code points from every script the bundled fonts cover, and some no font has. */
    private static final int[] SAMPLE = sample();

    private static int[] sample() {
        int[][] ranges = {
                {0x20, 0x7E}, {0xA0, 0x24F}, {0x370, 0x6FF}, {0x900, 0x97F}, {0xE00, 0xE7F},
                {0x10A0, 0x10FF}, {0x1E00, 0x1EFF}, {0x2000, 0x2BFF}, {0x3040, 0x30FF},
                {0x4E00, 0x4E3F}, {0xAC00, 0xAC3F}, {0xE000, 0xE00F}, {0xFB00, 0xFEFF},
                {0x1F300, 0x1F64F}, {0xFFFE, 0xFFFF}, {0x10FFFD, 0x10FFFD}};
        List<Integer> all = new ArrayList<>();
        for (int[] range : ranges) {
            for (int cp = range[0]; cp <= range[1]; cp++) {
                all.add(cp);
            }
        }
        return all.stream().mapToInt(Integer::intValue).toArray();
    }

    private static BitSet answers(Cmap cmap) {
        BitSet encodable = new BitSet(SAMPLE.length);
        for (int i = 0; i < SAMPLE.length; i++) {
            encodable.set(i, cmap.canEncode(SAMPLE[i]));
        }
        return encodable;
    }

    /** What the check answered before it kept character maps: a PDType0Font per face. */
    private record Reference(String name, BitSet encodable) {

        static Reference of(FontBinarySource source) throws IOException {
            try (PDDocument scratch = new PDDocument(); InputStream in = source.openStream()) {
                PDType0Font font = PDType0Font.load(scratch, in, true);
                BitSet encodable = new BitSet(SAMPLE.length);
                for (int i = 0; i < SAMPLE.length; i++) {
                    try {
                        font.encode(Character.toString(SAMPLE[i]));
                        encodable.set(i);
                    } catch (IOException | IllegalArgumentException noGlyph) {
                        // not encodable
                    }
                }
                return new Reference(String.valueOf(font.getName()), encodable);
            }
        }
    }

    private static List<MarkdownDiagnostic> check(MarkdownTheme theme, String family, String text) {
        DocumentTextStyle style = DocumentTextStyle.builder().fontName(FontName.of(family)).build();
        try (DocumentSession session = GraphCompose.document().create()) {
            session.pageFlow(flow -> flow.addSection("Body", body -> body
                    .addParagraph(p -> p.text(text).textStyle(style))));
            return TextCoverage.check(session.roots(), theme);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static FontBinarySource regular(FontName name) {
        return DefaultFonts.bundledFamilies().stream().filter(f -> f.name().equals(name)).findFirst()
                .flatMap(FontFamilyDefinition::fontSourceSet).orElseThrow().regular();
    }

    private static byte[] bytes(FontBinarySource source) throws IOException {
        try (InputStream in = source.openStream()) {
            return in.readAllBytes();
        }
    }

    private static Path write(Path dir, String file, byte[] bytes) throws IOException {
        return Files.write(dir.resolve(file), bytes);
    }

    private static FontBinarySource userFont(Path dir, String file, byte[] bytes) throws IOException {
        return FontFamilyDefinition.files("User " + file, write(dir, file, bytes)).build()
                .fontSourceSet().orElseThrow().regular();
    }

    private interface Opener {
        InputStream open() throws Exception;
    }

    private static FontBinarySource source(String description, Opener opener) {
        return new FontBinarySource() {
            @Override
            public InputStream openStream() throws IOException {
                try {
                    return opener.open();
                } catch (IOException e) {
                    throw e;
                } catch (Exception e) {
                    throw new IOException(e);
                }
            }

            @Override
            public String description() {
                return description;
            }
        };
    }

    private static FontBinarySource memory(String description, byte[] bytes) {
        return source(description, () -> new ByteArrayInputStream(bytes));
    }

    /** A copy of a TrueType font whose every cmap subtable record says the given platform and encoding. */
    private static byte[] withCmapIds(byte[] font, int platform, int encoding) {
        ByteBuffer buffer = ByteBuffer.wrap(font.clone());
        int cmap = tableOffset(buffer, "cmap");
        int subtables = buffer.getShort(cmap + 2) & 0xFFFF;
        for (int i = 0; i < subtables; i++) {
            buffer.putShort(cmap + 4 + 8 * i, (short) platform);
            buffer.putShort(cmap + 6 + 8 * i, (short) encoding);
        }
        return buffer.array();
    }

    private static byte[] withTableRenamed(byte[] font, String tag, String newTag) {
        ByteBuffer buffer = ByteBuffer.wrap(font.clone());
        buffer.put(tableRecord(buffer, tag), newTag.getBytes(StandardCharsets.US_ASCII));
        return buffer.array();
    }

    private static int tableOffset(ByteBuffer font, String tag) {
        return font.getInt(tableRecord(font, tag) + 8);
    }

    private static int tableRecord(ByteBuffer font, String tag) {
        int tables = font.getShort(4) & 0xFFFF;
        for (int i = 0; i < tables; i++) {
            int record = 12 + 16 * i;
            byte[] name = new byte[4];
            font.get(record, name);
            if (new String(name, StandardCharsets.US_ASCII).equals(tag)) {
                return record;
            }
        }
        throw new IllegalArgumentException("no " + tag + " table");
    }
}
