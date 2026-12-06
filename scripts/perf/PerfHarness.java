import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The measuring side of the performance scenario; {@code perf.sh} drives it.
 *
 * <p>It uses only the library's public API that every measured version has
 * ({@code MarkdownComposer.create}, {@code render}, {@code toPdfBytes}, {@code toDocxBytes},
 * {@code DefaultMarkdownTheme.light/dark}, {@code MarkdownTheme.builder(base).imageResolver}),
 * plus PDFBox, which the library already depends on, for reading the PDF back.</p>
 *
 * <p>One render is the whole call a user makes: build a composer for the theme, render the
 * Markdown and produce the bytes. Every mode prints one result line of {@code key=value} pairs
 * starting with the mode name; a broken invariant ends the run with exit code 1.</p>
 *
 * <p>The measured corpus is the <em>comparable</em> one: the benchmark without the one case
 * that the 0.5.0 release cannot render to PDF (see {@link #NESTED_TABLE}), so every version
 * renders the same bytes. {@code variant=full} uses the whole benchmark instead, and the
 * {@code full} mode records whether a version renders it at all.</p>
 *
 * <pre>
 * full     corpus= theme= format=                         the whole benchmark once: OK or the failure
 * cold     corpus= theme= format= copies= out=            one render in a fresh JVM, file written
 * warm     corpus= theme= format= copies= warmup= runs= samples= out=   timed renders after warm-up
 * parallel corpus= theme= format= copies= threads= warmup= runs=   runs renders per thread
 * leak     corpus= theme= format= copies= renders= every=          heap after GC every N renders
 * check    corpus= format= copies= file=                  read the output back
 * stats    samples= unit=                                 median, p95, min, max of a sample file
 * </pre>
 */
public final class PerfHarness {

    /** The accepted benchmark; any other bytes are refused. */
    static final String CORPUS_SHA_256 = "f5440607cee15639d509e4a32d80b4fbd46cb30a576c02df7e5c877a49947cd3";

    /**
     * The case left out of the comparable corpus: the table nested in item 2 of section 9
     * ("Complex Nested Elements"), with the blank line after it. Release 0.5.0 stops the PDF
     * render on it ("Table ... width exceeds available width"); its DOCX renders.
     */
    static final String NESTED_TABLE = "   | Parameter | Value |\n"
            + "   |---|---|\n"
            + "   | Width | 210 mm |\n"
            + "   | Height | 297 mm |\n"
            + "   | Orientation | Portrait |\n"
            + "\n";

    /** The comparable corpus: the benchmark without {@link #NESTED_TABLE}. */
    static final String COMPARABLE_SHA_256 = "edc1446127b2cbe9162791f1dfaf100f34ac924cdd5cc3c5ad93c6f5d1f05d1e";

    /** The two remote images of the benchmark, served from the corpus folder so no run uses the network. */
    static final Map<String, String> IMAGES = Map.of(
            "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=800&q=80", "images/landscape.png",
            "https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png", "images/square.png");

    /**
     * Text the output must contain, once per copy at least. Plain ASCII from sections spread over
     * the whole benchmark, so a copy that lost a section or a copy that was never added shows.
     */
    static final List<String> MARKERS = List.of(
            "Typography and Text Formatting",
            "Dokumentenerstellung",
            "Lists and Nested Content",
            "Code Blocks",
            "Column Alignment",
            "Multi-page Table",
            "Complex Nested Elements",
            "Conclusion");

    private static final AtomicInteger RENDERS = new AtomicInteger();

    private PerfHarness() {
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 0) {
            throw new IllegalArgumentException("usage: PerfHarness <mode> key=value...");
        }
        Map<String, String> opts = options(Arrays.copyOfRange(args, 1, args.length));
        PrintStream out = System.out;
        try {
            switch (args[0]) {
                case "full" -> full(opts, out);
                case "cold" -> cold(opts, out);
                case "warm" -> warm(opts, out);
                case "parallel" -> parallel(opts, out);
                case "leak" -> leak(opts, out);
                case "check" -> check(opts, out);
                case "stats" -> stats(opts, out);
                default -> throw new IllegalArgumentException("unknown mode " + args[0]);
            }
        } catch (Failure f) {
            System.err.println("FAIL " + args[0] + ": " + f.getMessage());
            System.exit(1);
        }
    }

    // ---- modes ----

    /** A version that cannot render the whole benchmark is a finding to record, not a broken run. */
    private static void full(Map<String, String> o, PrintStream out) throws IOException {
        Map<String, String> whole = new LinkedHashMap<>(o);
        whole.put("variant", "full");
        whole.put("copies", "1");
        Job job = Job.of(whole);
        String result;
        try {
            result = "OK bytes=" + job.render().length;
        } catch (RuntimeException e) {
            String message = String.valueOf(e.getMessage()).replaceAll("\\s+", "_");
            result = "FAIL error=" + e.getClass().getSimpleName() + ":" + message;
        }
        out.printf(Locale.ROOT, "full format=%s theme=%s result=%s%n", job.format, o.getOrDefault("theme", "light"), result);
    }

    private static void cold(Map<String, String> o, PrintStream out) throws IOException {
        Job job = Job.of(o);
        long t0 = System.nanoTime();
        byte[] bytes = job.render();
        Path file = Path.of(need(o, "out"));
        Files.write(file, bytes);
        long t1 = System.nanoTime();
        long sinceStart = System.currentTimeMillis() - ManagementFactory.getRuntimeMXBean().getStartTime();
        expectRenders(1);
        out.printf(Locale.ROOT, "cold format=%s copies=%d renderMs=%.3f jvmStartToFileMs=%d bytes=%d%n",
                job.format, job.copies, ms(t1 - t0), sinceStart, bytes.length);
    }

    private static void warm(Map<String, String> o, PrintStream out) throws IOException {
        Job job = Job.of(o);
        int warmup = positive(o, "warmup", true);
        int runs = positive(o, "runs", false);
        for (int i = 0; i < warmup; i++) {
            job.render();
        }
        expectRenders(warmup);
        resetHeapPeaks();
        double[] samples = new double[runs];
        double[] allocated = new double[runs];
        byte[] last = null;
        for (int i = 0; i < runs; i++) {
            long a0 = allocatedBytes();
            long t0 = System.nanoTime();
            last = job.render();
            samples[i] = ms(System.nanoTime() - t0);
            allocated[i] = allocatedBytes() - a0;
        }
        expectRenders(warmup + runs);
        long heapPeak = heapPeakBytes();
        long live = heapAfterGc();
        writeSamples(Path.of(need(o, "samples")), samples);
        // The last timed render is the file the content check reads back.
        Files.write(Path.of(need(o, "out")), last);
        out.printf(Locale.ROOT,
                "warm format=%s copies=%d warmupDone=%d runs=%d %s unit=ms allocatedPerRenderMedianBytes=%.0f"
                        + " heapPeakBytes=%d heapLiveAfterGcBytes=%d rssPeakLifetime=%s%n",
                job.format, job.copies, warmup, samples.length, Stats.of(samples), Stats.of(allocated).median,
                heapPeak, live, rssPeak());
    }

    private static void parallel(Map<String, String> o, PrintStream out) throws Exception {
        Job job = Job.of(o);
        int threads = positive(o, "threads", false);
        int warmup = positive(o, "warmup", false);
        int runs = positive(o, "runs", false);
        byte[] reference = null;
        for (int i = 0; i < warmup; i++) {
            reference = job.render();
        }
        expectRenders(warmup);
        Content expected = Content.of(job.format, reference);
        resetHeapPeaks();
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        AtomicInteger errors = new AtomicInteger();
        List<String> firstErrors = Collections.synchronizedList(new ArrayList<>());
        List<Future<byte[]>> done = new ArrayList<>();
        long t0 = System.nanoTime();
        for (int t = 0; t < threads; t++) {
            done.add(pool.submit(() -> {
                byte[] last = null;
                for (int i = 0; i < runs; i++) {
                    try {
                        last = job.render();
                    } catch (RuntimeException | IOException e) {
                        errors.incrementAndGet();
                        if (firstErrors.size() < 3) {
                            firstErrors.add(e.toString());
                        }
                    }
                }
                return last;
            }));
        }
        List<byte[]> lastPerThread = new ArrayList<>();
        for (Future<byte[]> f : done) {
            lastPerThread.add(f.get());
        }
        long elapsed = System.nanoTime() - t0;
        pool.shutdown();
        int total = threads * runs;
        expectRenders(warmup + total);
        // A render that went wrong without throwing: each thread's last output must read back
        // like the single-thread one, text for text.
        int differing = 0;
        for (byte[] bytes : lastPerThread) {
            if (bytes == null || !Content.of(job.format, bytes).sameAs(expected)) {
                differing++;
            }
        }
        out.printf(Locale.ROOT,
                "parallel format=%s copies=%d threads=%d rendersPerThread=%d renders=%d errors=%d differingOutputs=%d"
                        + " wallMs=%.1f rendersPerSecond=%.3f heapPeakBytes=%d rssPeakLifetime=%s%n",
                job.format, job.copies, threads, runs, total, errors.get(), differing, ms(elapsed),
                total / (elapsed / 1e9), heapPeakBytes(), rssPeak());
        if (errors.get() > 0) {
            throw new Failure(errors.get() + " parallel renders failed, first: " + firstErrors);
        }
        if (differing > 0) {
            throw new Failure(differing + " threads produced output that differs from the single-thread render");
        }
    }

    private static void leak(Map<String, String> o, PrintStream out) throws IOException {
        Job job = Job.of(o);
        int renders = positive(o, "renders", false);
        int every = positive(o, "every", false);
        List<Long> heap = new ArrayList<>();
        heap.add(heapAfterGc());
        for (int i = 1; i <= renders; i++) {
            job.render();
            if (i % every == 0) {
                heap.add(heapAfterGc());
            }
        }
        expectRenders(renders);
        // Recorded, not judged. The slope is fitted from the first checkpoint after renders on:
        // the very first renders fill caches by design.
        double slope = 0;
        int n = heap.size() - 1;
        if (n >= 2) {
            double mx = 0;
            double my = 0;
            for (int i = 1; i <= n; i++) {
                mx += (double) i * every;
                my += heap.get(i);
            }
            mx /= n;
            my /= n;
            double sxy = 0;
            double sxx = 0;
            for (int i = 1; i <= n; i++) {
                double dx = (double) i * every - mx;
                sxy += dx * (heap.get(i) - my);
                sxx += dx * dx;
            }
            slope = sxy / sxx;
        }
        out.printf(Locale.ROOT, "leak format=%s copies=%d renders=%d every=%d heapAfterGcBytes=%s slopeBytesPerRender=%.1f%n",
                job.format, job.copies, renders, every, join(heap), slope);
    }

    private static void check(Map<String, String> o, PrintStream out) throws IOException {
        String format = formatOf(o);
        int copies = positive(o, "copies", false);
        byte[] bytes = Files.readAllBytes(Path.of(need(o, "file")));
        // The same accepted source, or no check at all.
        Corpus.load(Path.of(need(o, "corpus"))).text(o.getOrDefault("variant", "comparable"));
        Content content = Content.of(format, bytes);
        StringBuilder found = new StringBuilder();
        List<String> wrong = new ArrayList<>();
        for (int i = 0; i < MARKERS.size(); i++) {
            int n = content.markerCounts.get(i);
            found.append(found.length() == 0 ? "" : ",").append(MARKERS.get(i).replace(' ', '_')).append(':').append(n);
            // Every marker is once in the corpus: a missing copy and a duplicated one both show.
            if (n != copies) {
                wrong.add(MARKERS.get(i) + " (" + n + " of " + copies + ")");
            }
        }
        out.printf(Locale.ROOT, "check format=%s copies=%d %s=%s bytes=%d markers=%s result=%s%n",
                format, copies, format.equals("pdf") ? "pages" : "pagesDeclared", content.pages, bytes.length,
                found, wrong.isEmpty() ? "PASS" : "FAIL");
        if (!wrong.isEmpty()) {
            throw new Failure("content check failed, marker counts: " + wrong);
        }
    }

    /** What a rendered file reads back as: page count, how often each marker occurs, a hash of all its text. */
    private record Content(String pages, List<Integer> markerCounts, String textSha256) {

        static Content of(String format, byte[] bytes) throws IOException {
            String text;
            String pages;
            if (format.equals("pdf")) {
                try (PDDocument doc = Loader.loadPDF(bytes)) {
                    text = new PDFTextStripper().getText(doc);
                    pages = Integer.toString(doc.getNumberOfPages());
                }
            } else {
                Map<String, String> parts = docxParts(bytes, "word/document.xml", "docProps/app.xml");
                String xml = parts.get("word/document.xml");
                if (xml == null) {
                    throw new Failure("the DOCX has no word/document.xml");
                }
                text = docxText(xml);
                // A DOCX writer lays out no pages; this is only what it declares, if anything.
                String app = parts.get("docProps/app.xml");
                Matcher m = app == null ? null : Pattern.compile("<Pages>(\\d+)</Pages>").matcher(app);
                pages = m != null && m.find() ? m.group(1) : "none";
            }
            String flat = text.replaceAll("\\s+", " ");
            List<Integer> counts = new ArrayList<>();
            for (String marker : MARKERS) {
                counts.add(count(flat, marker));
            }
            return new Content(pages, counts, sha256(flat.getBytes(StandardCharsets.UTF_8)));
        }

        boolean sameAs(Content other) {
            return pages.equals(other.pages) && markerCounts.equals(other.markerCounts)
                    && textSha256.equals(other.textSha256);
        }
    }

    private static void stats(Map<String, String> o, PrintStream out) throws IOException {
        List<String> lines = Files.readAllLines(Path.of(need(o, "samples")), StandardCharsets.UTF_8);
        double[] values = lines.stream().map(String::trim).filter(l -> !l.isEmpty())
                .mapToDouble(Double::parseDouble).toArray();
        if (values.length == 0) {
            throw new Failure("no samples in " + o.get("samples"));
        }
        out.printf(Locale.ROOT, "stats %s unit=%s%n", Stats.of(values), o.getOrDefault("unit", "ms"));
    }

    // ---- the render ----

    /** One kind of render: theme, format and the corpus repeated {@code copies} times. */
    private record Job(MarkdownTheme theme, String format, int copies, String markdown) {

        static Job of(Map<String, String> o) throws IOException {
            Corpus corpus = Corpus.load(Path.of(need(o, "corpus")));
            int copies = positive(o, "copies", false);
            MarkdownTheme base = switch (o.getOrDefault("theme", "light")) {
                case "light" -> DefaultMarkdownTheme.light();
                case "dark" -> DefaultMarkdownTheme.dark();
                default -> throw new IllegalArgumentException("theme is light or dark");
            };
            MarkdownTheme theme = MarkdownTheme.builder(base).imageResolver(corpus.resolver()).build();
            String variant = o.getOrDefault("variant", "comparable");
            return new Job(theme, formatOf(o), copies, corpus.repeated(corpus.text(variant), copies));
        }

        byte[] render() throws IOException {
            RENDERS.incrementAndGet();
            MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render(markdown);
            return format.equals("pdf") ? rendered.toPdfBytes() : rendered.toDocxBytes();
        }
    }

    /** The accepted benchmark and its images. */
    private record Corpus(String markdown, Map<String, byte[]> images) {

        static Corpus load(Path dir) throws IOException {
            byte[] bytes = Files.readAllBytes(dir.resolve("rendering-benchmark.md"));
            String sha = sha256(bytes);
            if (!sha.equals(CORPUS_SHA_256)) {
                throw new Failure("the corpus is not the accepted benchmark, its SHA-256 is " + sha);
            }
            Map<String, byte[]> images = new LinkedHashMap<>();
            for (Map.Entry<String, String> e : IMAGES.entrySet()) {
                images.put(e.getKey(), Files.readAllBytes(dir.resolve(e.getValue())));
            }
            return new Corpus(new String(bytes, StandardCharsets.UTF_8), images);
        }

        /** An unknown address fails the render rather than being drawn as alt text. */
        ImageResolver resolver() {
            return address -> {
                byte[] b = images.get(address);
                if (b == null) {
                    throw new IllegalArgumentException("no local image for " + address);
                }
                return Optional.of(b);
            };
        }

        /** {@code full}: the benchmark as it is; {@code comparable}: without {@link #NESTED_TABLE}. */
        String text(String variant) {
            return switch (variant) {
                case "full" -> markdown;
                case "comparable" -> {
                    int at = markdown.indexOf(NESTED_TABLE);
                    if (at < 0 || markdown.indexOf(NESTED_TABLE, at + 1) >= 0) {
                        throw new Failure("the case to leave out is not in the benchmark exactly once");
                    }
                    String cut = markdown.substring(0, at) + markdown.substring(at + NESTED_TABLE.length());
                    String sha = sha256(cut.getBytes(StandardCharsets.UTF_8));
                    if (!sha.equals(COMPARABLE_SHA_256)) {
                        throw new Failure("the comparable corpus has SHA-256 " + sha + ", expected " + COMPARABLE_SHA_256);
                    }
                    yield cut;
                }
                default -> throw new IllegalArgumentException("variant is comparable or full");
            };
        }

        /** {@code text} {@code copies} times, one blank line between copies. */
        String repeated(String text, int copies) {
            String joined = String.join("\n\n", Collections.nCopies(copies, text));
            long expected = (long) copies * text.length() + 2L * (copies - 1);
            if (joined.length() != expected) {
                throw new Failure("the repeated corpus has " + joined.length() + " chars, expected " + expected);
            }
            return joined;
        }
    }

    // ---- measuring helpers ----

    private static void expectRenders(int expected) {
        if (RENDERS.get() != expected) {
            throw new Failure("made " + RENDERS.get() + " renders, expected " + expected);
        }
    }

    private static void resetHeapPeaks() {
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                pool.resetPeakUsage();
            }
        }
    }

    /**
     * The sum of each heap pool's peak since the last reset. The pools peak at different moments,
     * so this is an upper bound of the heap in use, not the exact simultaneous peak.
     */
    private static long heapPeakBytes() {
        long sum = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP) {
                sum += pool.getPeakUsage().getUsed();
            }
        }
        return sum;
    }

    private static long heapAfterGc() {
        for (int i = 0; i < 3; i++) {
            System.gc();
        }
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    /** Bytes this thread has allocated so far (HotSpot's thread MXBean; -1 where it is missing). */
    private static long allocatedBytes() {
        if (ManagementFactory.getThreadMXBean() instanceof com.sun.management.ThreadMXBean bean) {
            return bean.getCurrentThreadAllocatedBytes();
        }
        return -1;
    }

    /**
     * The process's peak resident set over its whole life, warm-up included: VmHWM on Linux,
     * PeakWorkingSet64 on Windows.
     */
    static String rssPeak() {
        try {
            Path status = Path.of("/proc/self/status");
            if (Files.isReadable(status)) {
                for (String line : Files.readAllLines(status)) {
                    if (line.startsWith("VmHWM:")) {
                        long kb = Long.parseLong(line.replaceAll("\\D", ""));
                        return Long.toString(kb * 1024);
                    }
                }
            }
            if (System.getProperty("os.name", "").startsWith("Windows")) {
                long pid = ProcessHandle.current().pid();
                Process p = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                        "(Get-Process -Id " + pid + ").PeakWorkingSet64").redirectErrorStream(true).start();
                String value = new String(p.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).trim();
                if (p.waitFor() == 0 && value.matches("\\d+")) {
                    return value;
                }
            }
        } catch (IOException | RuntimeException e) {
            return "unavailable";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return "unavailable";
    }

    /** Median, nearest-rank p95, min and max. */
    record Stats(int n, double median, double p95, double min, double max) {

        static Stats of(double[] values) {
            double[] v = values.clone();
            Arrays.sort(v);
            int n = v.length;
            double median = n % 2 == 1 ? v[n / 2] : (v[n / 2 - 1] + v[n / 2]) / 2;
            double p95 = v[(int) Math.ceil(0.95 * n) - 1];
            return new Stats(n, median, p95, v[0], v[n - 1]);
        }

        @Override
        public String toString() {
            return String.format(Locale.ROOT, "n=%d median=%.3f p95=%.3f min=%.3f max=%.3f spreadPct=%.1f",
                    n, median, p95, min, max, median == 0 ? 0 : 100 * (max - min) / median);
        }
    }

    // ---- small helpers ----

    private static Map<String, String> docxParts(byte[] docx, String... names) throws IOException {
        List<String> wanted = List.of(names);
        Map<String, String> parts = new LinkedHashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                if (wanted.contains(e.getName())) {
                    parts.put(e.getName(), new String(zip.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
        }
        return parts;
    }

    /** The text of every {@code w:t}, runs joined as they are, a line break per paragraph. */
    private static String docxText(String xml) {
        StringBuilder sb = new StringBuilder();
        Matcher m = Pattern.compile("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>|</w:p>").matcher(xml);
        while (m.find()) {
            sb.append(m.group(1) == null ? "\n" : unescape(m.group(1)));
        }
        return sb.toString();
    }

    private static String unescape(String s) {
        return s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                .replace("&apos;", "'").replace("&amp;", "&");
    }

    private static int count(String haystack, String needle) {
        int n = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + needle.length())) {
            n++;
        }
        return n;
    }

    private static void writeSamples(Path file, double[] samples) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (double s : samples) {
            sb.append(String.format(Locale.ROOT, "%.3f%n", s));
        }
        Files.writeString(file, sb.toString());
    }

    private static String join(List<Long> values) {
        StringBuilder sb = new StringBuilder();
        for (Long v : values) {
            sb.append(sb.length() == 0 ? "" : ",").append(v);
        }
        return sb.toString();
    }

    private static Map<String, String> options(String[] args) {
        Map<String, String> o = new LinkedHashMap<>();
        for (String a : args) {
            int eq = a.indexOf('=');
            if (eq <= 0) {
                throw new IllegalArgumentException("not key=value: " + a);
            }
            o.put(a.substring(0, eq), a.substring(eq + 1));
        }
        return o;
    }

    private static String need(Map<String, String> o, String key) {
        String v = o.get(key);
        if (v == null || v.isEmpty()) {
            throw new IllegalArgumentException("missing " + key + "=");
        }
        return v;
    }

    private static int positive(Map<String, String> o, String key, boolean zeroAllowed) {
        int v = Integer.parseInt(need(o, key));
        if (v < (zeroAllowed ? 0 : 1)) {
            throw new IllegalArgumentException(key + " must be " + (zeroAllowed ? ">= 0" : ">= 1"));
        }
        return v;
    }

    private static String formatOf(Map<String, String> o) {
        String f = need(o, "format");
        if (!f.equals("pdf") && !f.equals("docx")) {
            throw new IllegalArgumentException("format is pdf or docx");
        }
        return f;
    }

    private static double ms(long nanos) {
        return nanos / 1_000_000.0;
    }

    private static String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A broken invariant of the measurement: the run is not valid. */
    private static final class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }
}
