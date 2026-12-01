package io.github.demchaav.markdown.containers;

import com.demcha.compose.document.style.DocumentInsets;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.render.NodeRenderer;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import java.awt.geom.Rectangle2D;

import static io.github.demchaav.markdown.containers.Containers.TABLE;
import static io.github.demchaav.markdown.containers.Containers.THEME;
import static io.github.demchaav.markdown.containers.Containers.TOKENS;
import static io.github.demchaav.markdown.containers.Containers.composer;
import static io.github.demchaav.markdown.containers.Containers.nest;
import static io.github.demchaav.markdown.containers.Containers.textLeft;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Renderers written against the 0.5.0 API, which had no width in the context, compile and
 * render as they did: the width they hand on is the theme's content width, as before.
 */
class LegacyRendererTest {

    /** A 0.5.0 custom block: a plain section with no insets of its own. */
    private static final NodeRenderer<CustomBlockNode> PLAIN_BLOCK =
            (node, host, ctx) -> host.addSection(section -> ctx.renderBlocks(node.content(), section));

    /** A 0.5.0 quote renderer that insets its text and calls nothing new. */
    private static final NodeRenderer<QuoteNode> PADDED_QUOTE = (node, host, ctx) -> host.addSection(box -> {
        box.padding(new DocumentInsets(4, 20, 4, 20));
        ctx.withTextColor(ctx.tokens().colors().muted()).renderBlocks(node.content(), box);
    });

    @Test
    void customBlockWithoutInsetsKeepsAPageWideTable() {
        MarkdownTheme theme = MarkdownTheme.builder(THEME).customBlock("plain", PLAIN_BLOCK).build();
        byte[] pdf = composer(theme).render(":::plain\nBlock text.\n\n" + TABLE + ":::\n").toPdfBytes();
        PdfMarks marks = PdfMarks.read(pdf);
        Rectangle2D table = Containers.pdfTable(marks, "HDRA");
        assertThat(marks.text()).contains("Blocktext.");
        assertThat(table.getMinX()).isCloseTo(textLeft(), Offset.offset(0.01));
        assertThat(table.getWidth()).isCloseTo(TOKENS.page().contentWidth() - 2, Offset.offset(0.01));
    }

    @Test
    void paddedQuoteRendererStillRendersItsText() {
        MarkdownTheme theme = MarkdownTheme.builder(THEME).renderer(QuoteNode.class, PADDED_QUOTE).build();
        String markdown = nest("First quoted paragraph.\n\nSecond quoted paragraph.", "> ");
        assertThat(PdfMarks.read(composer(theme).render(markdown).toPdfBytes()).text())
                .contains("Firstquotedparagraph.").contains("Secondquotedparagraph.");
        assertThat(DocxTables.read(composer(theme).render(markdown).toDocxBytes()).allText())
                .contains("First quoted paragraph.").contains("Second quoted paragraph.");
    }
}
