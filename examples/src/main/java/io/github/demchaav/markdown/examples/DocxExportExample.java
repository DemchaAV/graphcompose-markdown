package io.github.demchaav.markdown.examples;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;

import java.nio.file.Path;

/**
 * Exports Markdown to an editable Word (DOCX) document — {@code Rendered.writeDocx(Path)} (beta).
 * Requires {@code io.github.demchaav:graph-compose-render-docx} on the classpath.
 *
 * <pre>
 *   ../mvnw -f pom.xml exec:java \
 *     -Dexec.mainClass=io.github.demchaav.markdown.examples.DocxExportExample
 * </pre>
 */
public final class DocxExportExample {

    private DocxExportExample() {
    }

    public static void main(String[] args) throws Exception {
        String markdown = """
                # DOCX Export (Beta)

                The same themed Markdown model that produces PDFs can also export to
                **editable Word documents** via GraphCompose's semantic DOCX backend.

                ## Highlights

                - **Rich inline styling:** *italic*, ~~strikethrough~~, `inline code`, and [links](https://github.com/DemchaAV/GraphCompose)
                - **Structured blocks:** lists, quotes, alerts, code panels, and GFM tables

                | Feature | Status |
                | :--- | :---: |
                | PDF output | Stable |
                | DOCX output | Beta |

                > [!NOTE]
                > DOCX export is marked `@Beta` while layout parity with PDF continues to mature.
                """;

        Path out = Path.of("docx-export.docx");
        MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render(markdown)
                .writeDocx(out);

        System.out.println("Wrote " + out.toAbsolutePath());
    }
}
