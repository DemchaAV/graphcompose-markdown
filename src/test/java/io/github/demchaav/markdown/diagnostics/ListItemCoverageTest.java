package io.github.demchaav.markdown.diagnostics;

import com.demcha.compose.document.dsl.ListBuilder;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.render.NodeRenderer;
import io.github.demchaav.markdown.render.RenderContext;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The characters of a list are checked wherever the list puts them: in an engine list item's
 * text, in the blocks the item holds, in its sub-items, and in the markers the list draws as text.
 */
class ListItemCoverageTest {

    private static final MarkdownTheme LIGHT = DefaultMarkdownTheme.light();

    /**
     * A custom renderer's engine lists, which the diagnostics check sees as they are (the
     * library's own lists are engine lists only in the DOCX): an item's first paragraph is its
     * text, a trailing list its sub-items, every other block one of its blocks.
     */
    private static final MarkdownTheme ENGINE_LISTS = MarkdownTheme.builder(LIGHT)
            .renderer(ListNode.class, (node, host, ctx) -> host.addList(list -> fill(list, node, ctx))).build();

    private static void fill(ListBuilder list, ListNode node, RenderContext ctx) {
        list.numbered().hangingIndent(true);
        for (ListItemNode item : node.items()) {
            List<MarkdownNode> content = item.content();
            boolean lead = !content.isEmpty() && content.get(0) instanceof ParagraphNode;
            boolean trailing = content.size() > (lead ? 1 : 0) && content.get(content.size() - 1) instanceof ListNode;
            List<MarkdownNode> blocks = content.subList(lead ? 1 : 0, content.size() - (trailing ? 1 : 0));
            list.item(spec -> {
                spec.rich(runs -> {
                    if (lead) {
                        ctx.inline().appendInto(runs, ((ParagraphNode) content.get(0)).content(), ctx.paragraphInline());
                    }
                });
                if (!blocks.isEmpty()) {
                    // the item's column is narrower than the page: a table is laid out to fit it
                    spec.blocks(section -> ctx.withAvailableWidth(ctx.availableWidth() - 40)
                            .renderBlocks(blocks, section));
                }
                if (trailing) {
                    spec.subItems(sub -> fill(sub, (ListNode) content.get(content.size() - 1), ctx));
                }
            });
        }
    }

    @Test
    void aCharacterRemovedInsideTheBlockOfAnEngineListItemIsReported() {
        List<MarkdownDiagnostic> found = MarkdownComposer.create(ENGINE_LISTS).render("""
                1. Item \uE000 text
                   ```
                   code \uE001 here
                   ```
                2. Next
                """).diagnostics();
        assertThat(found).filteredOn(RemovedCharacter.class::isInstance)
                .extracting(d -> ((RemovedCharacter) d).codePoint()).containsExactly(0xE000, 0xE001);
    }

    @Test
    void aGlyphMissingInTheBlockOrTheSubItemOfAnEngineListItemIsReported() {
        List<MarkdownDiagnostic> found = MarkdownComposer.create(ENGINE_LISTS).render("""
                1. Item
                   > quoted 日
                2. Next
                   1. sub 本
                """).diagnostics();
        assertThat(found).filteredOn(MissingGlyph.class::isInstance)
                .extracting(d -> ((MissingGlyph) d).codePoint()).containsExactly((int) '日', (int) '本');
    }

    /** Strict DOCX checks the document it writes, where the library's numbered lists are Word lists. */
    @Test
    void strictDocxRefusesACharacterRemovedInsideTheBlockOfAWordListItem() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.builder().theme(LIGHT).strictMode(true).build()
                .render("1. Item\n   ```\n   code \uE001 here\n   ```\n2. Next\n");
        assertThatThrownBy(rendered::toDocxBytes).isInstanceOfSatisfying(MarkdownDiagnosticsException.class,
                e -> assertThat(e.diagnostics()).filteredOn(RemovedCharacter.class::isInstance)
                        .extracting(d -> ((RemovedCharacter) d).codePoint()).containsExactly(0xE001));
    }

    @Test
    void aTextMarkerThatTheFontCannotDrawIsReported() {
        // a custom renderer's lists: a flat list with its own marker, and a nested one whose
        // second level takes the engine's default marker
        NodeRenderer<ListNode> custom = (node, host, ctx) -> {
            host.addList(list -> list.marker("\u25AA").items("flat"));
            host.addList(list -> list.addItem("outer", sub -> sub.addItem("inner")));
            // a marker made of runs whose text no font of the PDF can draw
            host.addList(list -> list.marker(rich -> rich.plain("\u65E5")).items("rich"));
        };
        MarkdownTheme theme = MarkdownTheme.builder(LIGHT).renderer(ListNode.class, custom).build();
        List<MarkdownDiagnostic> found = MarkdownComposer.create(theme).render("- any\n").diagnostics();
        assertThat(found).filteredOn(MissingGlyph.class::isInstance)
                .extracting(d -> ((MissingGlyph) d).codePoint()).containsExactly(0x25AA, 0x25E6, 0x65E5);
    }

    @Test
    void theChildrenOfAnItemThatDrawsNothingAreCheckedAtItsDepth() {
        // the empty, unmarked item has no row, so the engine draws its child at depth 0 with the
        // depth-0 default bullet, which Helvetica has; the depth-1 default (U+25E6) is never drawn
        NodeRenderer<ListNode> custom = (node, host, ctx) -> host.addList(list -> list
                .markerFor(0, com.demcha.compose.document.node.ListMarker.none())
                .addItem("", sub -> sub.addItem("inner")));
        MarkdownTheme theme = MarkdownTheme.builder(LIGHT).renderer(ListNode.class, custom).build();
        assertThat(MarkdownComposer.create(theme).render("- any\n").diagnostics()).isEmpty();
    }

    @Test
    void aTableRowTallerThanAPageInsideAnEngineListItemIsReportedAsCut() {
        StringBuilder words = new StringBuilder();
        for (int i = 0; i < 1500; i++) {
            words.append(String.format("word%04d ", i));
        }
        // a numbered list whose first item starts with the table, as an engine list
        List<MarkdownDiagnostic> found = MarkdownComposer.create(ENGINE_LISTS).render(
                "1. | Head |\n   |---|\n   | " + words + "|\n2. Next\n").diagnostics();
        assertThat(found).filteredOn(ClippedContent.class::isInstance).hasSize(1);
    }

    @Test
    void theMarkersOfTheLibrarysListsAreNotReported() {
        assertThat(MarkdownComposer.create(LIGHT).render("""
                1. one
                   - two
                     - [ ] three
                10. ten
                """).diagnostics()).isEmpty();
    }
}
