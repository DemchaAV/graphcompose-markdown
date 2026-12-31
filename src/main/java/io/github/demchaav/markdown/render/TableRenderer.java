package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.ParagraphBuilder;
import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.dsl.SectionBuilder;
import com.demcha.compose.document.node.DocumentNode;
import com.demcha.compose.document.node.TextAlign;
import com.demcha.compose.document.node.TextDirection;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentInsets;
import com.demcha.compose.document.style.DocumentStroke;
import com.demcha.compose.document.style.DocumentTextStyle;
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
 * Renders a GFM table with a styled header row that repeats on every page the table continues
 * on, and per-column alignment. The table takes the width its container leaves; its columns
 * share that width by their content ({@link TableColumnWidths}), so a column of short values
 * stays narrow and long text gets the room. The widths are fixed columns, the same for every
 * output format.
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
        double tableWidth = ctx.availableWidth() - 2.0;
        if (!(tableWidth > 0)) {
            throw new IllegalStateException(String.format(Locale.ROOT,
                    "No room for a table of %d columns: the container leaves %.2f pt", cols, ctx.availableWidth()));
        }
        DocumentStroke border = new DocumentStroke(style.border(), style.borderWidth());
        InlineStyle base = ctx.styles().paragraphInline();
        InlineStyle headerInline = cellInline(base, style, style.headerText(), true);
        InlineStyle bodyInline = cellInline(base, style, style.bodyText(), false);

        List<List<TableCellNode>> rows = new ArrayList<>();
        rows.add(node.header());
        rows.addAll(node.bodyRows());
        List<List<RichText>> texts = new ArrayList<>(rows.size());
        List<List<RichText>> columnTexts = new ArrayList<>(cols);
        for (int i = 0; i < cols; i++) {
            columnTexts.add(new ArrayList<>(rows.size()));
        }
        for (int r = 0; r < rows.size(); r++) {
            List<TableCellNode> row = rows.get(r);
            InlineStyle inline = r == 0 ? headerInline : bodyInline;
            List<RichText> rowTexts = new ArrayList<>(cols);
            for (int i = 0; i < cols; i++) {
                RichText rich = ctx.inline().render(i < row.size() ? row.get(i).content() : List.of(), inline);
                rowTexts.add(rich);
                columnTexts.get(i).add(rich);
            }
            texts.add(rowTexts);
        }
        TableColumnWidths.Content content = ctx.measureColumns(columnTexts);
        double[] widths = TableColumnWidths.share(tableWidth, content.natural(), content.word(), style.cellPadding());
        DocumentInsets[] paddings = new DocumentInsets[cols];
        for (int i = 0; i < cols; i++) {
            paddings[i] = cellPadding(style, widths[i]);
        }

        host.addTable(table -> {
            DocumentTableColumn[] columns = new DocumentTableColumn[cols];
            for (int i = 0; i < cols; i++) {
                columns[i] = DocumentTableColumn.fixed(widths[i]);
            }
            table.columns(columns);
            // The engine draws the header row again at the top of each page the table continues
            // on, and marks it w:tblHeader in DOCX so that Word repeats it too.
            table.repeatHeader();
            table.headerCells(buildRow(rows.get(0), texts.get(0), node.alignments(), ctx, style, paddings, border,
                    true));
            for (int r = 1; r < rows.size(); r++) {
                table.rowCells(buildRow(rows.get(r), texts.get(r), node.alignments(), ctx, style, paddings, border,
                        false));
            }
        });
    }

    private static List<DocumentTableCell> buildRow(List<TableCellNode> cells, List<RichText> texts,
                                                    List<ColumnAlignment> alignments, RenderContext ctx,
                                                    MarkdownStyles.TableStyle style, DocumentInsets[] paddings,
                                                    DocumentStroke border, boolean header) {
        int cols = texts.size();
        // The same leading as a body paragraph of the cell's font size. Without it the lines of a
        // cell are only the font's height apart, and the background of a wrapped inline-code line,
        // which is taller than that and drawn later, covers the bottom of the line above. Where the
        // theme's line-spacing multiplier leaves less leading than that overhang (about 2 pt at
        // the default sizes; a multiplier of 1.0 or less leaves none), the cover remains.
        double lineSpacing = ctx.styles().lineLeading(style.fontSize());
        DocumentTextStyle own = BuiltinRenderers.ownStyle(style.family());
        List<DocumentTableCell> out = new ArrayList<>(cols);
        for (int i = 0; i < cols; i++) {
            ColumnAlignment alignment = i < alignments.size() ? alignments.get(i) : ColumnAlignment.NONE;
            List<InlineNode> content = i < cells.size() ? cells.get(i).content() : List.of();
            RichText rich = texts.get(i);
            DocumentInsets cellPadding = paddings[i];
            // Cell paragraphs bypass ParagraphRenderer, so place the footnote back-anchors here
            // too — otherwise a footnote first cited in a table cell has a dead back-link: the
            // first on the paragraph (anchor(null) is a no-op on the builder), each other one on a
            // bare section around it, which then becomes the cell's node.
            List<String> backAnchors = BuiltinRenderers.footnoteBackAnchors(content, ctx);
            String backAnchor = backAnchors.isEmpty() ? null : backAnchors.get(0);
            // The cell runs the way its first letter does, and a column the table leaves unaligned
            // takes the side that direction starts from: an Arabic cell sits at the right.
            var paragraph = new ParagraphBuilder().rich(rich).textStyle(own).direction(TextDirection.AUTO)
                    .lineSpacing(lineSpacing).anchor(backAnchor);
            if (alignment != ColumnAlignment.NONE) {
                paragraph.align(textAlign(alignment));
            }
            // The cell's own text style, which the PDF sets before drawing the cell even when the
            // cell holds a paragraph and no text of its own.
            DocumentTableStyle.Builder cellStyle = DocumentTableStyle.builder()
                    .textStyle(own)
                    .padding(cellPadding)
                    .stroke(border)
                    .textAnchor(anchor(alignment))
                    .fillColor(header ? style.headerFill() : style.rowFill());
            DocumentNode built = paragraph.build();
            DocumentNode cellNode = built;
            if (backAnchors.size() > 1) {
                SectionBuilder wrapped = new SectionBuilder();
                wrapped.anchor(backAnchors.get(1));
                BuiltinRenderers.nestInAnchors(wrapped, backAnchors.subList(2, backAnchors.size()),
                        in -> in.add(built));
                cellNode = wrapped.build();
            }
            out.add(DocumentTableCell.node(cellNode).withStyle(cellStyle.build()));
        }
        return out;
    }

    /**
     * The theme's cell padding, unless this column is too narrow for it. The engine refuses a
     * fixed column narrower than its left and right padding, so only then — in a very narrow
     * container or with very many columns — the side padding of that column shrinks to leave the
     * text one font size of room, down to zero. Top and bottom padding never change.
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
