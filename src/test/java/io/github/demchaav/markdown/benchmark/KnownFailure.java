package io.github.demchaav.markdown.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A failure that is known but not fixed: the id of one check and exactly what it observes. Each
 * one is a file with these two lines, and is removed by deleting the file:
 *
 * <pre>
 * check: pdf.example
 * observed: what the check reports
 * </pre>
 */
public record KnownFailure(String file, String check, String observed) {

    private static final Pattern FILE_NAME = Pattern.compile("\\d+\\.\\d+-[a-z0-9]+(-[a-z0-9]+)*\\.txt");
    private static final String CHECK = "check: ";
    private static final String OBSERVED = "observed: ";

    /**
     * Reads the source folder, because the build output can still hold deleted files. Git keeps
     * no empty folder, so a missing folder means that there are no known failures.
     */
    static List<KnownFailure> load() throws IOException {
        Path benchmark = Path.of(System.getProperty("basedir", ""), "src/test/resources/markdown/benchmark");
        if (!Files.isRegularFile(benchmark.resolve("rendering-benchmark.md"))) {
            throw new IllegalStateException("not the source folder of the benchmark: " + benchmark.toAbsolutePath());
        }
        return load(benchmark.resolve("known-failures"));
    }

    public static List<KnownFailure> load(Path folder) throws IOException {
        if (Files.notExists(folder)) {
            return List.of();
        }
        List<KnownFailure> out = new ArrayList<>();
        try (Stream<Path> files = Files.list(folder)) {
            for (Path file : files.sorted().toList()) {
                out.add(parse(file.getFileName().toString(), Files.readString(file, StandardCharsets.UTF_8)));
            }
        }
        return out;
    }

    /** Any line ends are accepted, because a checkout may change them. */
    static KnownFailure parse(String file, String content) {
        if (!FILE_NAME.matcher(file).matches()) {
            throw new IllegalArgumentException("malformed name of a known failure: " + file);
        }
        List<String> lines = content.lines().toList();
        if (lines.size() != 2 || !lines.get(0).startsWith(CHECK) || !lines.get(1).startsWith(OBSERVED)) {
            throw new IllegalArgumentException(file + " must have one '" + CHECK + "' line, then one '"
                    + OBSERVED + "' line");
        }
        String check = lines.get(0).substring(CHECK.length());
        String observed = lines.get(1).substring(OBSERVED.length());
        if (check.isBlank() || observed.isBlank()) {
            throw new IllegalArgumentException(file + " has an empty value");
        }
        return new KnownFailure(file, check, observed);
    }
}
