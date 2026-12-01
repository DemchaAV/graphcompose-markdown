package io.github.demchaav.markdown.benchmark;

import io.github.demchaav.markdown.benchmark.BenchmarkCheck.NotReached;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Result;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Renders the unchanged benchmark to PDF and DOCX, as a whole and section by section, and accepts
 * exactly the failures listed in {@code src/test/resources/markdown/benchmark/known-failures/}.
 *
 * <p>To fix a failure, change the renderer and delete its file. A new failure must be fixed. Page
 * images, Microsoft Word, the page breaks Word makes, and the shaping and order of Arabic text
 * are not checked here and still need a person to look at them.</p>
 */
class BenchmarkCorpusTest {

    @Test
    void benchmarkHasExactlyTheKnownFailures() throws Exception {
        BenchmarkSource source = BenchmarkSource.load();
        List<BenchmarkCheck> checks = BenchmarkChecks.run(
                new BenchmarkRenders(source, DefaultMarkdownTheme.light()));
        List<KnownFailure> known = KnownFailure.load();

        System.out.println(summary(checks, known));
        assertThat(BenchmarkVerdict.problems(checks, known)).isEmpty();
    }

    /** Names what could not be looked at, so that it is not taken for checked. */
    static String summary(List<BenchmarkCheck> checks, List<KnownFailure> known) {
        StringBuilder out = new StringBuilder("Rendering benchmark: " + checks.size() + " checks, "
                + known.size() + " known failures");
        for (BenchmarkCheck check : checks) {
            List<String> notReached = check.results().stream()
                    .filter(r -> r instanceof NotReached).map(Result::target).distinct().toList();
            if (!notReached.isEmpty()) {
                out.append("\n  not reached: ").append(check.id()).append(" (").append(check.reads()).append(") in ")
                        .append(String.join(", ", notReached));
            }
        }
        return out.toString();
    }
}
