package io.github.demchaav.markdown.render;

import com.demcha.compose.GraphCompose;
import com.demcha.compose.document.api.DocumentSession;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.TableNode;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The tables and lists of one render measure their text in one probe session
 * ({@link RenderContext#renderBlocks}): it is opened once, emptied before each measurement, and
 * closed when the render ends or fails; and the layout it gives is the layout a new session per
 * table gives, to the last bit.
 */
class SharedProbeTest {

    /** The default light theme with no images, so nothing is fetched. */
    private static final MarkdownTheme THEME = MarkdownTheme.builder(DefaultMarkdownTheme.light())
            .imageResolver(source -> Optional.empty()).build();

    private static final String TABLES = """
            | ID | Description | Price |
            |---:|:------------|:-----:|
            | 1 | A long description that needs more room than the others | 9.99 |
            | 22 | `code` and **bold** and [a link](https://example.com) | 10 |

            1. first
            2. second

            > | Quoted | Table |
            > |---|---|
            > | short | a much longer cell in a quote |

            | A |
            |---|
            | x |
            """;

    /** Hands out probe sessions and keeps each, to look at afterwards. */
    private static final class Sessions implements Supplier<DocumentSession> {
        final List<DocumentSession> opened = new ArrayList<>();

        @Override
        public DocumentSession get() {
            DocumentSession session = TableColumnWidths.probeSession();
            opened.add(session);
            return session;
        }
    }

    private static RenderContext context(MarkdownTheme theme) {
        return new RenderContext(theme, new MarkdownStyles(theme.tokens()),
                new InlineRenderer(theme.emojiResolver(), theme.imageResolver()), theme.imageResolver());
    }

    private static MarkdownDocument parse(String markdown, MarkdownTheme theme) {
        return MarkdownComposer.create(theme).render(markdown).document();
    }

    private static DocumentSession session(MarkdownTheme theme) {
        DocumentSession session = GraphCompose.document().pageSize(theme.tokens().page().pageSize()).create();
        session.margin(theme.tokens().page().margin());
        theme.fontFamilies().forEach(session::registerFontFamily);
        return session;
    }

    /** The document's layout with the render's shared probe: the blocks through renderBlocks. */
    private static Object sharedProbeLayout(MarkdownDocument document, MarkdownTheme theme) {
        try (DocumentSession session = session(theme)) {
            RenderContext ctx = context(theme);
            session.pageFlow(flow -> flow.addSection("Body", body -> ctx.renderBlocks(document.blocks(), body)));
            return session.layoutSnapshot();
        }
    }

    /**
     * The document's layout with a new probe session per table: the same spacing and blocks,
     * each block rendered on its own, outside renderBlocks.
     */
    private static Object probePerTableLayout(MarkdownDocument document, MarkdownTheme theme) {
        try (DocumentSession session = session(theme)) {
            RenderContext ctx = context(theme);
            session.pageFlow(flow -> flow.addSection("Body", body -> {
                body.spacing(ctx.styles().blockSpacing());
                for (MarkdownNode block : document.blocks()) {
                    ctx.renderBlock(block, body);
                }
            }));
            return session.layoutSnapshot();
        }
    }

    @Test
    void oneProbeSessionServesEveryTableAndListOfARenderAndIsClosedAtItsEnd() {
        Sessions sessions = new Sessions();
        RenderContext ctx = context(THEME);
        ctx.probeSessions(sessions);
        MarkdownDocument document = parse(TABLES, THEME);
        try (DocumentSession session = session(THEME)) {
            session.pageFlow(flow -> flow.addSection("Body", body -> ctx.renderBlocks(document.blocks(), body)));
            // three tables and an ordered list measured; the render session is still open
            assertThat(sessions.opened).hasSize(1);
            assertThat(sessions.opened.get(0).isClosed()).isTrue();
            assertThat(session.isClosed()).isFalse();
        }
    }

    @Test
    void aFailedRenderClosesItsProbeAndTheNextRenderOpensItsOwn() {
        MarkdownTheme failing = MarkdownTheme.builder(THEME).renderer(ParagraphNode.class, (node, host, ctx) -> {
            throw new IllegalStateException("paragraph refused");
        }).build();
        Sessions sessions = new Sessions();
        RenderContext ctx = context(failing);
        ctx.probeSessions(sessions);
        // a table is measured, then the paragraph after it fails the render
        MarkdownDocument document = parse("| A | B |\n|---|---|\n| 1 | 2 |\n\nA paragraph.\n", failing);
        try (DocumentSession session = session(failing)) {
            assertThatThrownBy(() -> session.pageFlow(flow -> flow.addSection("Body",
                    body -> ctx.renderBlocks(document.blocks(), body))))
                    .satisfies(thrown -> {
                        Throwable root = thrown;
                        while (root.getCause() != null) {
                            root = root.getCause();
                        }
                        assertThat(root).hasMessage("paragraph refused");
                    });
        }
        assertThat(sessions.opened).hasSize(1);
        assertThat(sessions.opened.get(0).isClosed()).isTrue();

        // The same context renders again: a new probe session, closed at the end again.
        MarkdownDocument tablesOnly = parse(TABLES, THEME);
        try (DocumentSession session = session(THEME)) {
            session.pageFlow(flow -> flow.addSection("Body", body -> ctx.renderBlocks(tablesOnly.blocks(), body)));
        }
        assertThat(sessions.opened).hasSize(2);
        assertThat(sessions.opened).allMatch(DocumentSession::isClosed);
    }

    @Test
    void theWidthsOfOneRenderAreNotKeptForTheNext() {
        // the second render has exactly the cells of the first: it lays them out again
        Sessions sessions = new Sessions();
        RenderContext ctx = context(THEME);
        ctx.probeSessions(sessions);
        MarkdownDocument document = parse(TABLES, THEME);
        for (int render = 0; render < 2; render++) {
            try (DocumentSession session = session(THEME)) {
                session.pageFlow(flow -> flow.addSection("Body", body -> ctx.renderBlocks(document.blocks(), body)));
            }
        }
        assertThat(sessions.opened).hasSize(2).allMatch(DocumentSession::isClosed);
    }

    @Test
    void aFailedRenderLeavesNoWidthsToTheNext() {
        MarkdownTheme failing = MarkdownTheme.builder(THEME).renderer(ParagraphNode.class, (node, host, ctx) -> {
            throw new IllegalStateException("paragraph refused");
        }).build();
        Sessions sessions = new Sessions();
        RenderContext ctx = context(failing);
        ctx.probeSessions(sessions);
        String table = "| A | B |\n|---|---|\n| 1 | 2 |\n";
        MarkdownDocument fails = parse(table + "\nA paragraph.\n", failing);
        try (DocumentSession session = session(failing)) {
            assertThatThrownBy(() -> session.pageFlow(flow -> flow.addSection("Body",
                    body -> ctx.renderBlocks(fails.blocks(), body)))).isNotNull();
        }

        // the same table again: measured in a new probe, not taken from the failed render
        MarkdownDocument same = parse(table, failing);
        try (DocumentSession session = session(failing)) {
            session.pageFlow(flow -> flow.addSection("Body", body -> ctx.renderBlocks(same.blocks(), body)));
        }
        assertThat(sessions.opened).hasSize(2).allMatch(DocumentSession::isClosed);
    }

    @Test
    void aTableRenderedOutsideRenderBlocksMeasuresInASessionOfItsOwn() {
        Sessions sessions = new Sessions();
        RenderContext ctx = context(THEME);
        ctx.probeSessions(sessions);
        List<MarkdownNode> tables = parse(TABLES, THEME).blocks().stream()
                .filter(TableNode.class::isInstance).toList();
        try (DocumentSession session = session(THEME)) {
            session.pageFlow(flow -> flow.addSection("Body", body -> tables.forEach(t -> ctx.renderBlock(t, body))));
        }
        assertThat(sessions.opened).hasSize(tables.size()).allMatch(DocumentSession::isClosed);
    }

    static Stream<String> documents() throws IOException {
        List<String> documents = new ArrayList<>();
        documents.add(read(Path.of("src/test/resources/markdown/benchmark/rendering-benchmark.md")));
        documents.add(read(Path.of("src/test/resources/markdown/table.md")));
        documents.add(read(Path.of("src/test/resources/markdown/master.md")));
        documents.add(read(Path.of("assets/readme/manual.md")));
        documents.add(TABLES);
        // a narrow column after a wide one, then the reverse: stale widths would show here
        documents.add("""
                | Wide header text here | n |
                |---|---|
                | x | y |

                | n | Wide header text here |
                |---|---|
                | y | x |

                | 中文字符 | 🚀 emoji | `a chip` |
                |---|---|---|
                | 一<br>二 | ✅ done |  |
                """);
        return documents.stream();
    }

    @ParameterizedTest
    @MethodSource("documents")
    void theSharedProbeLaysTheDocumentOutAsANewSessionPerTableDoes(String markdown) {
        MarkdownDocument document = parse(markdown, THEME);
        assertThat(sharedProbeLayout(document, THEME)).isEqualTo(probePerTableLayout(document, THEME));
    }

    @Test
    void concurrentRendersGiveTheLayoutAndThePdfOfARenderAlone() throws Exception {
        String benchmark = read(Path.of("src/test/resources/markdown/benchmark/rendering-benchmark.md"));
        MarkdownDocument document = parse(benchmark, THEME);
        Object layout = sharedProbeLayout(document, THEME);
        String pdf = maskedPdf(MarkdownComposer.create(THEME).render(benchmark).toPdfBytes());
        int threads = 4;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        try {
            List<Callable<Object[]>> renders = new ArrayList<>();
            for (int t = 0; t < threads; t++) {
                renders.add(() -> new Object[]{sharedProbeLayout(document, THEME),
                        maskedPdf(MarkdownComposer.create(THEME).render(benchmark).toPdfBytes())});
            }
            for (Future<Object[]> done : pool.invokeAll(renders)) {
                Object[] result = done.get();
                assertThat(result[0]).isEqualTo(layout);
                assertThat(result[1]).isEqualTo(pdf);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    /** The PDF with its dates and file identifier masked, the parts that differ per write. */
    private static String maskedPdf(byte[] pdf) {
        return new String(pdf, StandardCharsets.ISO_8859_1)
                .replaceAll("D:\\d{14}[^)]*", "D:")
                .replaceAll("/ID ?\\[ ?<[0-9A-Fa-f]+> ?<[0-9A-Fa-f]+> ?]", "/ID[]");
    }

    private static String read(Path path) {
        try {
            return Files.readString(path, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
