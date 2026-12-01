package io.github.demchaav.markdown.benchmark;

import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Observer;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Reads;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.composer.UnsupportedMarkdownException;

import java.util.ArrayList;
import java.util.List;

import static io.github.demchaav.markdown.benchmark.BenchmarkRenders.WHOLE;

/** Every check of the benchmark: PDF, DOCX, both formats together, and strict mode. */
final class BenchmarkChecks {

    private BenchmarkChecks() {
    }

    static List<BenchmarkCheck> run(BenchmarkRenders renders) {
        List<BenchmarkCheck> checks = new ArrayList<>(PdfChecks.run(renders));
        checks.addAll(DocxChecks.run(renders));
        checks.add(new BenchmarkCheck("list-hanging-indent", Reads.POSITIONS_AND_STRUCTURE,
                "the paragraphs of a list item start where the text of the item starts")
                .on(renders.docx(WHOLE, 9), DocxChecks::hangingIndent)
                .on(renders.pdf(WHOLE, 9), PdfChecks::hangingIndent));
        checks.add(strict(renders, "strict.replaced-characters",
                renders.block("### Unicode and Multilingual Text", "## 2. Lists and Nested Content"),
                ink -> ink.glyphs().stream().anyMatch(PdfInk.Glyph::isReplaced)
                        ? "strict mode accepts text with replaced characters" : null));
        checks.add(strict(renders, "strict.formulas",
                renders.block("### Mathematical Expressions", "### Footnotes"),
                ink -> ink.draws(PdfChecks.INLINE_FORMULA) || ink.draws(PdfChecks.BLOCK_FORMULA)
                        ? "strict mode accepts formulas that are shown as source" : null));
        checks.add(strict(renders, "strict.mermaid",
                renders.block("### Mermaid Diagram", "### Inline HTML"),
                ink -> ink.draws("flowchart TD")
                        ? "strict mode accepts a Mermaid diagram that is shown as source" : null));
        return checks;
    }

    /**
     * Strict mode has to refuse a block only while normal mode replaces its characters or leaves
     * it as source. Each block is rendered on its own, so that no other block causes the refusal.
     */
    private static BenchmarkCheck strict(BenchmarkRenders renders, String id, String block,
                                         Observer<PdfInk> lossy) {
        return new BenchmarkCheck(id, Reads.STRICT_MODE,
                "strict mode refuses content that the PDF replaces or leaves as source")
                .on(renders.pdfOfBlock(id, block), ink -> {
                    String observation = lossy.observe(ink);
                    return observation == null || refuses(renders, block) ? null : observation;
                });
    }

    /** Only the strict-mode exception is a refusal. Any other one breaks the check. */
    static boolean refuses(BenchmarkRenders renders, String block) {
        try {
            MarkdownComposer.builder().theme(renders.theme()).strictMode(true).build().render(block).toPdfBytes();
            return false;
        } catch (UnsupportedMarkdownException e) {
            return true;
        }
    }
}
