package io.github.demchaav.markdown.visual;

import org.apache.fontbox.FontBoxFont;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.font.CIDFontMapping;
import org.apache.pdfbox.pdmodel.font.FontMapper;
import org.apache.pdfbox.pdmodel.font.FontMapping;
import org.apache.pdfbox.pdmodel.font.FontMappers;
import org.apache.pdfbox.pdmodel.font.PDCIDSystemInfo;
import org.apache.pdfbox.pdmodel.font.PDFontDescriptor;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * A test-only PDFBox {@link FontMapper} that draws every font a PDF names but does not embed from fixed
 * font files on the test classpath, never from the operating system.
 *
 * <p>The default theme writes the base-14 Helvetica and Courier without embedding them. When PDFBox
 * rasterises such a page it borrows a font installed on the machine, so the same PDF gives a different
 * image on Windows and on Linux. Here Helvetica's four faces are drawn with PT Sans and Courier's four
 * faces with Cousine, both from {@code graph-compose-fonts}. Only the page images change: the PDFs the
 * library writes are not touched. PT Sans is not metric-compatible with Helvetica; glyph positions stay
 * the PDF's own, so letter spacing in the images looks slightly uneven.</p>
 *
 * <p>The mapper is installed only for the duration of {@link #during}, which restores the previous mapper
 * afterwards, so no other test sees it. A font outside the eight is drawn with PT Sans and recorded in
 * {@link Log#unmapped()}, so the caller can fail instead of depending on the machine silently.</p>
 */
final class PinnedBase14Fonts implements FontMapper {

    /** The four Helvetica and four Courier base-14 names, and the file that draws each. */
    static final Map<String, String> FILES = Map.of(
            "Helvetica", "/fonts/google/ptsans/PT_Sans-Web-Regular.ttf",
            "Helvetica-Bold", "/fonts/google/ptsans/PT_Sans-Web-Bold.ttf",
            "Helvetica-Oblique", "/fonts/google/ptsans/PT_Sans-Web-Italic.ttf",
            "Helvetica-BoldOblique", "/fonts/google/ptsans/PT_Sans-Web-BoldItalic.ttf",
            "Courier", "/fonts/google/cousine/Cousine-Regular.ttf",
            "Courier-Bold", "/fonts/google/cousine/Cousine-Bold.ttf",
            "Courier-Oblique", "/fonts/google/cousine/Cousine-Italic.ttf",
            "Courier-BoldOblique", "/fonts/google/cousine/Cousine-BoldItalic.ttf");

    private static final String FALLBACK = FILES.get("Helvetica");
    private static final Object LOCK = new Object();
    private static final Map<String, TrueTypeFont> PARSED = new ConcurrentHashMap<>();

    /** What one {@link #during} call asked for: the fonts served from a pinned file, and the rest. */
    record Log(Map<String, String> served, Set<String> unmapped) {
    }

    /** Work that may fail with an {@link IOException}. */
    @FunctionalInterface
    interface Work<T> {
        T run() throws IOException;
    }

    private final Map<String, String> served = new TreeMap<>();
    private final Set<String> unmapped = new TreeSet<>();

    private PinnedBase14Fonts() {
    }

    /**
     * Runs {@code work} with this mapper installed and puts the previous mapper back afterwards, also
     * when {@code work} fails. Calls are serialised, because PDFBox keeps one mapper for the whole JVM.
     *
     * @param work the rasterising to do
     * @param log receives what the work asked for
     * @return what {@code work} returned
     */
    static <T> T during(Work<T> work, Consumer<Log> log) throws IOException {
        synchronized (LOCK) {
            FontMapper previous = FontMappers.instance();
            PinnedBase14Fonts pinned = new PinnedBase14Fonts();
            FontMappers.set(pinned);
            try {
                return work.run();
            } finally {
                FontMappers.set(previous);
                synchronized (pinned) {
                    log.accept(new Log(Map.copyOf(pinned.served), Set.copyOf(pinned.unmapped)));
                }
            }
        }
    }

    private synchronized TrueTypeFont font(String baseFont) {
        String file = FILES.get(baseFont);
        if (file == null) {
            unmapped.add(String.valueOf(baseFont));
            file = FALLBACK;
        } else {
            served.put(baseFont, file);
        }
        return PARSED.computeIfAbsent(file, PinnedBase14Fonts::parse);
    }

    private static TrueTypeFont parse(String file) {
        try (InputStream in = PinnedBase14Fonts.class.getResourceAsStream(file)) {
            if (in == null) {
                throw new IllegalStateException("graph-compose-fonts is not on the test classpath: missing " + file);
            }
            return new TTFParser().parse(new RandomAccessReadBuffer(in.readAllBytes()));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public FontMapping<TrueTypeFont> getTrueTypeFont(String baseFont, PDFontDescriptor fontDescriptor) {
        return new FontMapping<>(font(baseFont), false);
    }

    @Override
    public FontMapping<FontBoxFont> getFontBoxFont(String baseFont, PDFontDescriptor fontDescriptor) {
        return new FontMapping<>(font(baseFont), false);
    }

    @Override
    public CIDFontMapping getCIDFont(String baseFont, PDFontDescriptor fontDescriptor,
                                     PDCIDSystemInfo cidSystemInfo) {
        return new CIDFontMapping(null, font(baseFont), false);
    }
}
