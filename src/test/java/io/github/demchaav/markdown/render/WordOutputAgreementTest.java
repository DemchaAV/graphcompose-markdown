package io.github.demchaav.markdown.render;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The list renderer builds a Word list only when the document is built for DOCX, and it learns
 * that from {@link RenderContext#wordOutput()}. This records what that method answers while a
 * list is rendered, through every output path, and requires it to be the output's truth: DOCX
 * for the three DOCX writers, not DOCX for the PDF writers, the page images and the diagnostics.
 */
class WordOutputAgreementTest {

    @TempDir
    Path folder;

    @Test
    void everyDocxPathBuildsForWord() {
        assertThat(answers(r -> r.toDocxBytes())).as("toDocxBytes").containsOnly(true);
        assertThat(answers(r -> r.writeDocx(folder.resolve("a.docx")))).as("writeDocx(Path)").containsOnly(true);
        assertThat(answers(r -> r.writeDocx(new ByteArrayOutputStream()))).as("writeDocx(OutputStream)")
                .containsOnly(true);
    }

    @Test
    void everyPdfPagesAndDiagnosticsPathBuildsForThePdf() {
        assertThat(answers(r -> r.toPdfBytes())).as("toPdfBytes").containsOnly(false);
        assertThat(answers(r -> r.writePdf(folder.resolve("a.pdf")))).as("writePdf(Path)").containsOnly(false);
        assertThat(answers(r -> r.writePdf(new ByteArrayOutputStream()))).as("writePdf(OutputStream)")
                .containsOnly(false);
        assertThat(answers(r -> r.toImages(36))).as("toImages").containsOnly(false);
        assertThat(answers(r -> r.toImage(0, 36))).as("toImage").containsOnly(false);
        assertThat(answers(r -> r.diagnostics())).as("diagnostics").containsOnly(false);
    }

    /** What {@code wordOutput()} answered for each list rendered while {@code output} ran; never empty. */
    private static List<Boolean> answers(Consumer<MarkdownComposer.Rendered> output) {
        List<Boolean> answers = new ArrayList<>();
        ListRenderer lists = new ListRenderer();
        NodeRenderer<ListNode> recording = (node, host, ctx) -> {
            answers.add(ctx.wordOutput());
            lists.render(node, host, ctx);
        };
        MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .renderer(ListNode.class, recording).build();
        output.accept(MarkdownComposer.create(theme).render("1. One\n2. Two\n"));
        assertThat(answers).as("a list was rendered").isNotEmpty();
        return answers;
    }
}
