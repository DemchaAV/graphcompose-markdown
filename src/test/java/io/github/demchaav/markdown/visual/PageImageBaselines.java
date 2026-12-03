package io.github.demchaav.markdown.visual;

import com.demcha.compose.testing.visual.ImageDiff;
import com.demcha.compose.testing.visual.PdfVisualRegression;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Compares the pages of a PDF with PNG baselines, one file per page ({@code <name>-page-<n>.png},
 * {@code n} from 0).
 *
 * <p>Pages are rasterised by GraphCompose's {@link PdfVisualRegression#renderPages(byte[])} at scale
 * {@value #SCALE} with the base-14 fonts pinned ({@link PinnedBase14Fonts}), and compared by
 * {@link ImageDiff#compare}: a pixel differs when one channel moves by more than {@value #TOLERANCE},
 * and a page fails when more than {@value #BUDGET} pixels differ. An unchanged benchmark page renders
 * identical to the pixel run after run, so any difference fails; {@code BenchmarkVisualRegressionTest}
 * shows a shift, a clip and one missing full stop are each caught at these settings.</p>
 *
 * <p>This class closes two gaps of {@link PdfVisualRegression#assertMatchesBaseline}: a document with
 * fewer or more pages than baselines fails, naming both counts; and the images for review are written
 * under {@code target/visual-diffs/<name>/} (emptied at the start of every check), never next to the
 * baselines in the source tree.</p>
 *
 * <p>To accept new pages on purpose, run the tests with {@code -Dgraphcompose.visual.approve=true}
 * (GraphCompose's own switch, {@link PdfVisualRegression#APPROVE_PROPERTY}, or its environment variable
 * {@code GRAPHCOMPOSE_VISUAL_APPROVE=true}): the baselines are rewritten
 * from the current output, stale pages past the end are deleted, and nothing is compared. The changed
 * PNG files are then reviewed in the diff like any other change.</p>
 */
final class PageImageBaselines {

    static final float SCALE = 1.5f;
    static final int TOLERANCE = 6;
    static final long BUDGET = 0;

    private static final Pattern NAME = Pattern.compile("[a-z0-9][a-z0-9-]*");

    private final Path baselines;
    private final Path diffs;
    private final boolean approve;
    private final PdfVisualRegression rasteriser = PdfVisualRegression.standard().renderScale(SCALE);
    private PinnedBase14Fonts.Log lastFonts;

    PageImageBaselines(Path baselines, Path diffs, boolean approve) {
        this.baselines = baselines;
        this.diffs = diffs;
        this.approve = approve;
    }

    /**
     * The repository's baselines, with the approve switch from {@link #approveRequested()}.
     *
     * @throws IllegalStateException when approving is requested in CI (the {@code CI} environment variable
     *                               is set)
     */
    static PageImageBaselines inRepository() {
        boolean approve = approveRequested();
        refuseApproveInCi(approve);
        return new PageImageBaselines(Path.of("src", "test", "resources", "visual-baselines"),
                Path.of("target", "visual-diffs"), approve);
    }

    /** Approving in CI would rewrite the baselines on the runner and compare nothing, so it is refused. */
    private static void refuseApproveInCi(boolean approve) {
        if (approve && System.getenv("CI") != null) {
            throw new IllegalStateException("visual baselines are approved on a developer machine, not in CI");
        }
    }

    /**
     * Whether baselines are being approved: the system property {@code graphcompose.visual.approve}, or,
     * when it is not set, the environment variable {@code GRAPHCOMPOSE_VISUAL_APPROVE}, read as GraphCompose
     * reads them.
     */
    static boolean approveRequested() {
        String property = System.getProperty(PdfVisualRegression.APPROVE_PROPERTY);
        if (property != null) {
            return Boolean.parseBoolean(property);
        }
        return Boolean.parseBoolean(System.getenv("GRAPHCOMPOSE_VISUAL_APPROVE"));
    }

    Path baselines() {
        return baselines;
    }

    /** The fonts the last {@link #render} asked the pinned mapper for. */
    PinnedBase14Fonts.Log lastFonts() {
        return lastFonts;
    }

    /**
     * Rasterises every page with the pinned fonts.
     *
     * @throws AssertionError when the PDF names a non-embedded font that has no pinned file, because its
     *                        image would then depend on the machine
     */
    List<BufferedImage> render(byte[] pdf) throws IOException {
        List<BufferedImage> pages = PinnedBase14Fonts.during(() -> rasteriser.renderPages(pdf), l -> lastFonts = l);
        if (!lastFonts.unmapped().isEmpty()) {
            throw new AssertionError("the PDF uses non-embedded fonts with no pinned file, so their images "
                    + "would depend on the machine: " + lastFonts.unmapped());
        }
        return pages;
    }

    /** Rasterises {@code pdf} and compares it with the baselines called {@code name}. */
    void assertMatches(String name, byte[] pdf) throws IOException {
        assertMatches(name, render(pdf));
    }

    /**
     * Compares {@code pages} with the baselines called {@code name}, or rewrites them in approve mode.
     *
     * @throws AssertionError naming every page that differs, every missing or extra page, and where the
     *                        expected, actual and diff images were written
     */
    void assertMatches(String name, List<BufferedImage> pages) throws IOException {
        if (!NAME.matcher(name).matches()) {
            throw new IllegalArgumentException("a baseline name is lower-case letters, digits and '-': " + name);
        }
        Path out = diffs.resolve(name);
        deleteTree(out);
        Map<Integer, Path> stored = stored(name);
        if (approve) {
            Files.createDirectories(baselines);
            for (int page = 0; page < pages.size(); page++) {
                ImageIO.write(pages.get(page), "png", baselines.resolve(file(name, page)).toFile());
            }
            for (Map.Entry<Integer, Path> stale : stored.entrySet()) {
                if (stale.getKey() >= pages.size()) {
                    Files.delete(stale.getValue());
                }
            }
            return;
        }

        List<String> failures = new ArrayList<>();
        int expected = stored.isEmpty() ? 0 : stored.keySet().stream().mapToInt(Integer::intValue).max().getAsInt() + 1;
        if (stored.size() != expected) {
            failures.add("the baselines skip a page number: found " + stored.keySet());
        }
        if (expected != pages.size()) {
            failures.add(name + " has " + expected + " baseline page(s) but " + pages.size() + " page(s) were rendered");
        }
        for (int page = 0; page < Math.max(expected, pages.size()); page++) {
            Path baseline = stored.get(page);
            BufferedImage actual = page < pages.size() ? pages.get(page) : null;
            String where = "page " + (page + 1) + " (" + file(name, page) + ")";
            if (baseline == null) {
                write(out, page, "actual", actual);
                failures.add(where + ": no baseline; rendered image " + out.resolve(file(name, page, "actual")));
                continue;
            }
            BufferedImage wanted = ImageIO.read(baseline.toFile());
            if (wanted == null) {
                failures.add(where + ": the baseline is not a readable PNG: " + baseline);
                continue;
            }
            if (actual == null) {
                write(out, page, "expected", wanted);
                failures.add(where + ": not rendered; its baseline " + out.resolve(file(name, page, "expected")));
                continue;
            }
            ImageDiff.Result diff = ImageDiff.compare(wanted, actual, TOLERANCE);
            if (!diff.withinBudget(BUDGET)) {
                write(out, page, "expected", wanted);
                write(out, page, "actual", actual);
                write(out, page, "diff", diff.diffImage());
                failures.add(where + ": " + diff.summary() + " (tolerance " + TOLERANCE + ", budget " + BUDGET
                        + "); images in " + out);
            }
        }
        if (!failures.isEmpty()) {
            throw new AssertionError(name + " does not match its page images in " + baselines + ":\n  "
                    + String.join("\n  ", failures)
                    + "\nIf the change is intended, re-run with -D" + PdfVisualRegression.APPROVE_PROPERTY
                    + "=true and review the changed PNG files before committing them.");
        }
    }

    /** The baseline files called {@code name}, by page number. */
    private Map<Integer, Path> stored(String name) throws IOException {
        Map<Integer, Path> found = new TreeMap<>();
        if (!Files.isDirectory(baselines)) {
            return found;
        }
        Pattern page = Pattern.compile(Pattern.quote(name) + "-page-(0|[1-9]\\d{0,5})\\.png");
        try (Stream<Path> files = Files.list(baselines)) {
            files.forEach(f -> {
                Matcher m = page.matcher(f.getFileName().toString());
                if (m.matches()) {
                    found.put(Integer.parseInt(m.group(1)), f);
                }
            });
        }
        return found;
    }

    private static String file(String name, int page) {
        return name + "-page-" + page + ".png";
    }

    private static String file(String name, int page, String kind) {
        return name + "-page-" + page + "." + kind + ".png";
    }

    private static void write(Path out, int page, String kind, BufferedImage image) throws IOException {
        if (image == null) {
            return;
        }
        Files.createDirectories(out);
        String name = out.getFileName().toString();
        ImageIO.write(image, "png", out.resolve(file(name, page, kind)).toFile());
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> all = Files.walk(dir)) {
            all.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.delete(p);
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
        }
    }
}
