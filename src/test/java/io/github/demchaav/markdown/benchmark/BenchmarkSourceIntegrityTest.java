package io.github.demchaav.markdown.benchmark;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the rendering benchmark to the exact bytes it was accepted with.
 *
 * <p>The benchmark measures the renderers, so a failing render is fixed in the library and
 * never by editing this file. The hash also catches silent changes: a line-ending conversion,
 * or an editor stripping the trailing spaces that are Markdown hard line breaks. This test
 * says nothing about how the benchmark renders.</p>
 */
class BenchmarkSourceIntegrityTest {

    private static final String BENCHMARK = "/markdown/benchmark/rendering-benchmark.md";
    private static final String SHA_256 = "f5440607cee15639d509e4a32d80b4fbd46cb30a576c02df7e5c877a49947cd3";

    @Test
    void benchmarkIsByteForByteTheAcceptedSource() throws IOException, NoSuchAlgorithmException {
        byte[] source = read();

        assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source)))
                .as("SHA-256 of %s: fix the renderer, never the benchmark", BENCHMARK)
                .isEqualTo(SHA_256);
    }

    @Test
    void benchmarkKeepsItsHardLineBreaks() throws IOException {
        assertThat(new String(read(), StandardCharsets.UTF_8))
                .as("two trailing spaces are a hard line break")
                .contains("First line.  \nSecond line.  \nThird line.\n");
    }

    private static byte[] read() throws IOException {
        try (InputStream in = BenchmarkSourceIntegrityTest.class.getResourceAsStream(BENCHMARK)) {
            assertThat(in).as("%s is on the test classpath", BENCHMARK).isNotNull();
            return in.readAllBytes();
        }
    }
}
