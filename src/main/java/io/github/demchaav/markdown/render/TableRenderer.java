package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.ParagraphBuilder;
import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.dsl.SectionBuilder;
import com.demcha.compose.document.node.TextAlign;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentInsets;
import com.demcha.compose.document.style.DocumentStroke;
import com.demcha.compose.document.table.DocumentTableCell;
import com.demcha.compose.document.table.DocumentTableColumn;
import com.demcha.compose.document.table.DocumentTableStyle;
import com.demcha.compose.document.table.DocumentTableTextAnchor;
import io.github.demchaav.markdown.model.ColumnAlignment;
import io.github.demchaav.markdown.model.TableCellNode;
import io.github.demchaav.markdown.model.TableNode;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.theme.style.InlineStyle;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Renders a GFM table with even fixed columns, a styled header row that repeats on every page
 * the table continues on, and per-column alignment.
 */
public final class TableRenderer implements NodeRenderer<TableNode> {

    @Override
    public void render(TableNode node, SectionBuilder host, RenderContext ctx) {
        int cols = node.columnCount();
        if (cols == 0) {
            return;
        }
        MarkdownStyles.TableStyle style = ctx.styles().table();
        // The width left inside the enclosing containers; at the top level it is the theme's
        // content width, so top-level tables keep their size.
        double colWidth = (ctx.availableWidth() - 2.0) / cols;
        if (!(colWidth > 0)) {
            throw new IllegalStateException(String.format(Locale.ROOT,
                    "No room for a table of %d columns: the container leaves %.2f pt", cols, ctx.availableWidth()));
        }
        DocumentInsets cellPadding = cellPadding(style, colWidth);
        DocumentStroke border = new DocumentStroke(style.border(), style.borderWidth());
        InlineStyle base = ctx.styles().paragraphInline();
        InlineStyle headerInline = cellInline(base, style, style.headerText(), true);
        InlineStyle bodyInline = cellInline(base, style, style.bodyText(), false);

        host.addTable(table -> {
            DocumentTableColumn[] columns = new DocumentTableColumn[cols];
            for (int i = 0; i < cols; i++) {
                columns[i] = DocumentTableColumn.fixed(colWidth);
            }
            table.columns(columns);
            // The engine draws the header row again at the top of each page the table continues
            // on, and marks it w:tblHeader in DOCX so that Word repeats it too.
            table.repeatHeader();
            table.headerCells(buildRow(node.header(), node.alignments(), cols, ctx, headerInline, style,
                    cellPadding, border, true));
            for (List<TableCellNode> row : node.bodyRows()) {
                table.rowCells(buildRow(row, node.alignments(), cols, ctx, bodyInline, style, cellPadding, border,
                        false));
            }
        });
    }

    private static List<DocumentTableCell> buildRow(List<TableCellNode> cells, List<ColumnAlignment> alignments,
                                                    int cols, RenderContext ctx, InlineStyle inlineStyle,
                                                    MarkdownStyles.TableStyle style, DocumentInsets cellPadding,
                                                    DocumentStroke border, boolean header) {
        List<DocumentTableCell> out = new ArrayList<>(cols);
        for (int i = 0; i < cols; i++) {
            ColumnAlignment alignment = i < alignments.size() ? alignments.get(i) : ColumnAlignment.NONE;
            List<InlineNode> content = i < cells.size() ? cells.get(i).content() : List.of();
            RichText rich = ctx.inline().render(content, inlineStyle);
            // Cell paragraphs bypass ParagraphRenderer, so place the footnote back-anchor here
            // too — otherwise a footnote first cited in a table cell has a dead back-link.
            // anchor(null) is a no-op on the builder.
            String backAnchor = ctx.footnoteBackAnchor(content);
            var paragraph = new ParagraphBuilder().rich(rich).align(textAlign(alignment))
                    .anchor(backAnchor).build();
            DocumentTableStyle.Builder cellStyle = DocumentTableStyle.builder()
                    .padding(cellPadding)
                    .stroke(border)
                    .textAnchor(anchor(alignment))
                    .fillColor(header ? style.headerFill() : style.rowFill());
            out.add(DocumentTableCell.node(paragraph).withStyle(cellStyle.build()));
        }
        return out;
    }

    /**
     * The theme's cell padding, unless a column is too narrow for it. The engine refuses a fixed
     * column narrower than its left and right padding, so only then — in a very narrow container
     * or with very many columns — the side padding shrinks to leave the text one font size of
     * room, down to zero. A column just wide enough for the padding keeps it, with little room
     * left for text; such columns are an item for content-based column widths, not for this
     * guard. Top and bottom padding never change.
     */
    private static DocumentInsets cellPadding(MarkdownStyles.TableStyle style, double colWidth) {
        double padding = style.cellPadding();
        double side = colWidth >= 2 * padding ? padding
                : Math.min(padding, Math.max(0, (colWidth - style.fontSize()) / 2));
        return new DocumentInsets(padding, side, padding, side);
    }

    private static InlineStyle cellInline(InlineStyle base, MarkdownStyles.TableStyle style,
                                          DocumentColor color, boolean bold) {
        return new InlineStyle(style.family(), style.fontSize(), color, bold, false,
                base.codeFamily(), base.codeSize(), base.codeColor(), base.codeBackground(),
                base.linkColor(), base.underlineLinks());
    }

    private static TextAlign textAlign(ColumnAlignment alignment) {
        switch (alignment) {
            case CENTER:
                return TextAlign.CENTER;
            case RIGHT:
                return TextAlign.RIGHT;
            default:
                return TextAlign.LEFT;
        }
    }

    private static DocumentTableTextAnchor anchor(ColumnAlignment alignment) {
        switch (alignment) {
            case CENTER:
                return DocumentTableTextAnchor.CENTER;
            case RIGHT:
                return DocumentTableTextAnchor.CENTER_RIGHT;
            default:
                return DocumentTableTextAnchor.CENTER_LEFT;
        }
    }
}
