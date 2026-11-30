# Markdown Rendering Benchmark

**Document version:** 1.0.0  
**Author:** Engineering Team  
**Purpose:** PDF and DOCX rendering comparison

---

## 1. Typography and Text Formatting

This paragraph contains **bold text**, *italic text*, ***bold and italic text***, ~~strikethrough text~~ and `inline code`.

Mixed formatting: **a bold sentence with *italic words* and `inline code` inside it**.

### Heading Level 3

#### Heading Level 4

##### Heading Level 5

###### Heading Level 6

### Special Characters

- Currency: £100.50, $250.00, €99.99, ₴500
- Mathematics: 10 × 5 = 50, 100 ÷ 4 = 25
- Symbols: © ® ™ ± ≤ ≥ ≠ → ←
- Punctuation: "double quotes", 'single quotes', — em dash
- HTML entities: &amp; &lt; &gt; &quot;
- Escaped Markdown: \*not italic\*, \#not a heading

### Unicode and Multilingual Text

English: Document generation engine.

Українська: Генерація документів та форматування тексту.

Русский: Создание и редактирование документов.

Deutsch: Dokumentenerstellung und Größenänderung.

日本語: ドキュメントの生成と編集。

Arabic: إنشاء المستندات وتنسيق النصوص.

Emoji: 🚀 ✅ ⚠️ 📄 💻

---

## 2. Lists and Nested Content

### Unordered List

- Document generation
  - PDF export
    - Embedded fonts
    - Vector graphics
  - Word export
    - Editable paragraphs
    - Native tables
- Presentation generation
- Image rendering

### Ordered List

1. Parse the source document.
2. Build the document model.
   1. Resolve styles.
   2. Calculate element dimensions.
   3. Validate the layout.
3. Render the document.
4. Export the final file.

### Custom Starting Number

7. Seventh item
8. Eighth item
9. Ninth item

### Task List

- [x] Implement Markdown parser
- [x] Generate PDF documents
- [ ] Validate Word compatibility
- [ ] Complete performance benchmarks

### Mixed Formatting in Lists

- **Important:** Preserve the original formatting.
- *Optional:* Apply a custom theme.
- Execute `mvn clean install`.
- Read the [documentation](https://example.com/docs).

---

## 3. Blockquotes

> The quality of a document is determined not only by its content,
> but also by the consistency of its presentation.
>
> **Engineering principle:** One source, multiple output formats.

### Nested Blockquote

> This is the first level of a quotation.
>
> > This is a nested quotation with **bold text** and `inline code`.
>
> Back to the first level.

### Explicit Line Breaks

First line.  
Second line.  
Third line.

This is a separate paragraph.

---

## 4. Code Blocks

### Java

```java
public class DocumentService {

    public byte[] generate(String content) {
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("Empty content");
        }

        System.out.println("Generating document...");
        return content.getBytes(StandardCharsets.UTF_8);
    }
}
```

### JSON

```json
{
  "document": {
    "title": "PDF & DOCX",
    "version": "1.0.0",
    "enabled": true,
    "formats": ["PDF", "DOCX", "PPTX"],
    "description": "<example> & \"quoted text\""
  }
}
```

### SQL

```sql
SELECT
    d.id,
    d.title,
    COUNT(p.id) AS page_count
FROM documents d
LEFT JOIN pages p ON p.document_id = d.id
WHERE d.status = 'COMPLETED'
GROUP BY d.id, d.title
ORDER BY page_count DESC;
```

### HTML Escaping

```html
<div class="container">
    <h1>Hello & Welcome</h1>
    <p>Price: &pound;100</p>
</div>
```

### Plain Text and Whitespace

```
Column A       Column B       Column C
--------------------------------------
Value 1        Value 2        Value 3
    Indented text
        Double indented text

Empty line above.
```

### Long Code Line

```java
String message = "This is an intentionally long line of source code designed to test horizontal overflow, automatic wrapping, clipping and page boundary handling in document rendering engines.";
```

---

## 5. Tables

### Basic Table

| Product | Quantity | Unit Price | Total |
|---|---:|---:|---:|
| Laptop | 2 | £899.00 | £1,798.00 |
| Monitor | 3 | £249.50 | £748.50 |
| Keyboard | 5 | £79.99 | £399.95 |
| Mouse | 5 | £39.99 | £199.95 |
| **Total** | **15** | | **£3,146.40** |

### Column Alignment

| Left aligned | Center aligned | Right aligned |
|:---|:---:|---:|
| Alpha | Beta | 100 |
| Gamma | Delta | 200 |
| Epsilon | Zeta | 300 |

### Rich Text Inside Tables

| Feature | Description | Status |
|---|---|---|
| PDF | **High-quality** vector output | ✅ Complete |
| DOCX | *Editable* Word documents | ✅ Complete |
| API | Uses `POST /api/documents` | In progress |
| Documentation | [Read more](https://example.com) | Available |
| Deprecated | ~~Legacy renderer~~ | Removed |

### Long Content and Empty Cells

| ID | Description | Notes |
|---|---|---|
| 001 | This is a deliberately long description that should wrap naturally inside the table cell without overlapping neighbouring columns or extending beyond the page boundary. | Normal |
| 002 | Short text | |
| 003 | | Empty description |
| 004 | `very_long_identifier_without_any_natural_breakpoints_1234567890` | Overflow test |

---

## 6. Links and Images

Visit the [GraphCompose repository](https://github.com/DemchaAV/GraphCompose).

Automatic URL: <https://example.com>

Email: <developer@example.com>

### Reference Link

Read the [CommonMark specification][commonmark].

[commonmark]: https://spec.commonmark.org/

### Landscape Image

![Landscape photograph](https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=800&q=80)

*Figure 1. Landscape image with a caption.*

### Small Image

![GitHub logo](https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png)

*Figure 2. Square image with a caption.*

---

## 7. Advanced Markdown Extensions

### Mathematical Expressions

Inline formula: $E = mc^2$.

$$
\frac{-b \pm \sqrt{b^2 - 4ac}}{2a}
$$

### Footnotes

Document rendering requires accurate layout calculations.[^1]

[^1]: Layout calculations determine the position and dimensions of document elements.

### Mermaid Diagram

```mermaid
flowchart TD
    A[Markdown Source] --> B[Parser]
    B --> C[Document Model]
    C --> D[Layout Engine]
    D --> E[PDF]
    D --> F[DOCX]
    D --> G[PPTX]
```

### Inline HTML

This is <u>underlined text</u>.

H<sub>2</sub>O and x<sup>2</sup>.

<mark>Highlighted text</mark>.

### Admonition

> [!NOTE]
> This is an informational note.

> [!WARNING]
> This section tests support for Markdown extensions.

---

## 8. Multi-page Table

| ID | Component | Module | Status | Description |
|---:|---|---|---|---|
| 01 | Parser | Core | Complete | Markdown input parsing |
| 02 | Tokenizer | Core | Complete | Source token extraction |
| 03 | Document model | Core | Complete | Semantic representation |
| 04 | Style resolver | Layout | Complete | Style inheritance |
| 05 | Font manager | Layout | Complete | Font registration |
| 06 | Text measurement | Layout | Complete | Glyph measurement |
| 07 | Line wrapping | Layout | Complete | Paragraph wrapping |
| 08 | Page layout | Layout | Complete | Page dimensions |
| 09 | Pagination | Layout | Complete | Page break handling |
| 10 | Table layout | Layout | Complete | Column measurement |
| 11 | Row splitting | Layout | Testing | Multi-page rows |
| 12 | Cell alignment | Layout | Complete | Vertical alignment |
| 13 | Image renderer | Graphics | Complete | Raster image support |
| 14 | Vector graphics | Graphics | Complete | Shape rendering |
| 15 | Borders | Graphics | Complete | Border decoration |
| 16 | Backgrounds | Graphics | Complete | Background rendering |
| 17 | Transformations | Graphics | Testing | Coordinate transformations |
| 18 | PDF backend | Export | Complete | PDF generation |
| 19 | DOCX backend | Export | Complete | Word generation |
| 20 | PPTX backend | Export | Testing | Presentation generation |
| 21 | Font embedding | Export | Complete | Embedded font resources |
| 22 | Hyperlinks | Export | Complete | Interactive links |
| 23 | Bookmarks | Export | Complete | Document navigation |
| 24 | Metadata | Export | Complete | Document properties |
| 25 | Headers | Layout | Complete | Repeating page headers |
| 26 | Footers | Layout | Complete | Repeating page footers |
| 27 | Watermarks | Graphics | Complete | Background watermarks |
| 28 | Code highlighting | Markdown | Complete | Syntax highlighting |
| 29 | Nested lists | Markdown | Testing | List hierarchy |
| 30 | Blockquotes | Markdown | Complete | Quotation formatting |
| 31 | Inline formatting | Markdown | Complete | Rich text formatting |
| 32 | Footnotes | Markdown | Testing | Reference management |
| 33 | Unicode | Core | Complete | International characters |
| 34 | RTL text | Core | Testing | Right-to-left rendering |
| 35 | Performance | Testing | Complete | Throughput measurement |
| 36 | Concurrency | Testing | Testing | Parallel document generation |
| 37 | Memory usage | Testing | Complete | Allocation measurement |
| 38 | Compatibility | Testing | Testing | Office application support |
| 39 | Visual regression | Testing | Complete | Screenshot comparison |
| 40 | Final validation | Testing | Pending | Complete document verification |

---

## 9. Complex Nested Elements

1. **Document preparation**

   The following configuration defines the output format:

   ```json
   {
     "format": "PDF",
     "pageSize": "A4",
     "quality": "high"
   }
   ```

   > Configuration should be validated before rendering.

2. **Document generation**

   - Initialize the rendering engine.
   - Register the required fonts.
   - Process document elements.

   | Parameter | Value |
   |---|---|
   | Width | 210 mm |
   | Height | 297 mm |
   | Orientation | Portrait |

3. **Final validation**

   Verify the exported document against the original source.

---

## 10. Conclusion

A reliable rendering engine must preserve **content**, **structure**, and **visual consistency** across different output formats.

The generated document should remain readable, correctly paginated, and free from clipped content, missing elements, encoding errors, and unexpected blank pages.

> One source. Multiple formats. Consistent design.

---

**END OF DOCUMENT — BENCHMARK COMPLETE**
