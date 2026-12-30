package io.github.demchaav.markdown.features;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;

/**
 * The feature benchmark's files in the source tree ({@code src/test/resources/markdown/features/}),
 * read from there rather than from the build output, which can still hold deleted files. The two
 * documents are rendered with {@code renderFile}, so their relative image paths resolve against
 * this folder.
 */
final class FeatureSource {

    /** The main document: every feature in the table of the feature benchmark, no tall row. */
    static final String MAIN = "feature-benchmark.md";
    /** A table with one body row taller than a page, kept apart so that it hides no other check. */
    static final String TALL_ROW = "tall-row.md";

    /**
     * The accepted documents, as SHA-256 of their text with {@code \n} line ends. A change to a
     * document is a change to what the checks expect, so it changes these together with the
     * expected texts, pages and diagnostics.
     */
    static final String MAIN_SHA_256 = "66d8fb7551d32934099ba5dbccc9c426198d1126ffad6bfc84e8535a662d31e6";
    static final String TALL_ROW_SHA_256 = "2546966fa2c2758ebcfa80fa926cadad9f4ba98d98fb55a42acef56a45f30233";

    private FeatureSource() {
    }

    static Path folder() {
        Path folder = Path.of(System.getProperty("basedir", ""), "src/test/resources/markdown/features");
        if (!Files.isRegularFile(folder.resolve(MAIN))) {
            throw new IllegalStateException("not the source folder of the feature benchmark: " + folder.toAbsolutePath());
        }
        return folder;
    }

    static Path file(String name) {
        return folder().resolve(name);
    }

    /** The text of a file in the folder, with {@code \n} line ends. */
    static String text(String name) {
        try {
            return Files.readString(file(name), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The lines of a file in the folder, without blank lines and {@code ;;} comments. */
    static List<String> entries(String name) {
        return text(name).lines().filter(l -> !l.isBlank() && !l.startsWith(";;")).toList();
    }

    static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
