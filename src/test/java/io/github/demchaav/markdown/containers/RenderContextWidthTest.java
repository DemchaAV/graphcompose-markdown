package io.github.demchaav.markdown.containers;

import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentInsets;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.render.InlineRenderer;
import io.github.demchaav.markdown.render.NodeRenderer;
import io.github.demchaav.markdown.render.RenderContext;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;
import org.junit.jupiter.api.Test;

import static io.github.demchaav.markdown.containers.Containers.TABLE;
import static io.github.demchaav.markdown.containers.Containers.THEME;
import static io.github.demchaav.markdown.containers.Containers.TOKENS;
import static io.github.demchaav.markdown.containers.Containers.assertPdfTableFills;
import static io.github.demchaav.markdown.containers.Containers.composer;
import static io.github.demchaav.markdown.containers.Containers.nest;
import static io.github.demchaav.markdown.containers.Containers.textLeft;
import static io.github.demchaav.markdown.containers.Containers.textRight;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The width a {@link RenderContext} carries, and how derived contexts keep it. */
class RenderContextWidthTest {

    private static RenderContext context() {
        return new RenderContext(THEME, new MarkdownStyles(TOKENS),
                new InlineRenderer(THEME.emojiResolver(), THEME.imageResolver()), THEME.imageResolver());
    }

    @Test
    void publicConstructorStartsAtTheThemeContentWidth() {
        assertThat(context().availableWidth()).isEqualTo(TOKENS.page().contentWidth());
    }

    @Test
    void withAvailableWidthDerivesAndLeavesTheParentAlone() {
        RenderContext parent = context();
        RenderContext child = parent.withAvailableWidth(120);
        assertThat(child.availableWidth()).isEqualTo(120);
        assertThat(parent.availableWidth()).isEqualTo(TOKENS.page().contentWidth());
    }

    @Test
    void textColourAndWidthSurviveEachOther() {
        DocumentColor red = DocumentColor.rgb(200, 0, 0);
        RenderContext colourFirst = context().withTextColor(red).withAvailableWidth(120);
        RenderContext widthFirst = context().withAvailableWidth(120).withTextColor(red);
        assertThat(colourFirst.availableWidth()).isEqualTo(120);
        assertThat(widthFirst.availableWidth()).isEqualTo(120);
        assertThat(colourFirst.paragraphInline().color()).isEqualTo(red);
        assertThat(widthFirst.paragraphInline().color()).isEqualTo(red);
    }

    @Test
    void derivedContextsShareTheDocumentScope() {
        RenderContext parent = context();
        assertThat(parent.headingAnchor("Title")).isEqualTo("title");
        assertThat(parent.withAvailableWidth(120).headingAnchor("Title")).isEqualTo("title-1");
        assertThat(parent.withAvailableWidth(120).withTextColor(DocumentColor.BLACK).headingAnchor("Title"))
                .isEqualTo("title-2");
    }

    @Test
    void negativeWidthIsKeptAsZero() {
        assertThat(context().withAvailableWidth(-5).availableWidth()).isZero();
    }

    @Test
    void widthMustBeFinite() {
        assertThatThrownBy(() -> context().withAvailableWidth(Double.NaN))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> context().withAvailableWidth(Double.POSITIVE_INFINITY))
                .isInstanceOf(IllegalArgumentException.class);
    }

    /** A custom container that insets its children and passes the width down, as the docs show. */
    @Test
    void customContainerPassingItsWidthFitsATable() {
        double inset = 30;
        NodeRenderer<QuoteNode> boxed = (node, host, ctx) -> {
            RenderContext inner = ctx.withAvailableWidth(ctx.availableWidth() - 2 * inset);
            host.addSection(box -> {
                box.padding(new DocumentInsets(0, inset, 0, inset));
                inner.renderBlocks(node.content(), box);
            });
        };
        MarkdownTheme theme = MarkdownTheme.builder(THEME).renderer(QuoteNode.class, boxed).build();
        byte[] pdf = composer(theme).render(nest(TABLE, "> ")).toPdfBytes();
        assertPdfTableFills(pdf, textLeft() + inset, textRight() - inset);
    }
}
