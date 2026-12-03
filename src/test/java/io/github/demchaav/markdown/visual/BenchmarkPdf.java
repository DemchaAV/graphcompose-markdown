package io.github.demchaav.markdown.visual;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * The unchanged rendering benchmark ({@code src/test/resources/markdown/benchmark/}) as a PDF, in the
 * default light or dark theme, with its two images served from local files so nothing uses the network.
 *
 * <p>The SHA-256 and the two image addresses are copies of {@code BenchmarkSourceIntegrityTest.SHA_256}
 * and {@code BenchmarkRenders.LANDSCAPE_URL} / {@code SQUARE_URL}, which are package-private to the
 * benchmark harness; change them together.</p>
 */
final class BenchmarkPdf {

    /** The accepted benchmark; the same value the benchmark harness pins. */
    static final String SHA_256 = "f5440607cee15639d509e4a32d80b4fbd46cb30a576c02df7e5c877a49947cd3";

    private static final String LANDSCAPE_URL = "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=800&q=80";
    private static final String SQUARE_URL = "https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png";

    private BenchmarkPdf() {
    }

    /** The whole benchmark rendered with the default theme {@code light} or {@code dark}. */
    static byte[] render(String theme) {
        MarkdownTheme base = switch (theme) {
            case "light" -> DefaultMarkdownTheme.light();
            case "dark" -> DefaultMarkdownTheme.dark();
            default -> throw new IllegalArgumentException("no default theme " + theme);
        };
        MarkdownTheme withImages = MarkdownTheme.builder(base).imageResolver(images()).build();
        return MarkdownComposer.create(withImages).render(markdown()).toPdfBytes();
    }

    static String markdown() {
        byte[] bytes = resource("rendering-benchmark.md");
        String actual;
        try {
            actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        if (!actual.equals(SHA_256)) {
            throw new IllegalStateException("the benchmark is not the accepted source, its SHA-256 is " + actual);
        }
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
        try (InputStream in = BenchmarkPdf.class.getResourceAsStream("/markdown/benchmark/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test resource " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
