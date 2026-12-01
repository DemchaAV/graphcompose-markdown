package io.github.demchaav.markdown.benchmark;

import com.demcha.compose.document.api.DocumentPageSize;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;
import io.github.demchaav.markdown.theme.tokens.PageTokens;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;

/**
 * Renders the whole benchmark and each of its parts. Every output is rendered once and reused.
 * The images are local files mapped by their exact URL, so nothing uses the network.
 */
final class BenchmarkRenders {

    /** The whole document, where a part number is expected. */
    static final int WHOLE = -1;

    static final String LANDSCAPE_URL = "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=800&q=80";
    static final String SQUARE_URL = "https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png";

    private static final DocumentPageSize A5 = DocumentPageSize.of(419.53, 595.28);

    private final BenchmarkSource source;
    private final UnaryOperator<String> change;
    private final MarkdownTheme theme;
    private final MarkdownTheme pinnedFonts;
    private final MarkdownTheme pinnedFontsOnA5;
    private final Map<String, Rendering<?>> cache = new HashMap<>();

    BenchmarkRenders(BenchmarkSource source, MarkdownTheme base) {
        this(source, base, UnaryOperator.identity());
    }

    /**
     * For self-checks: {@code change} is applied to the text just before it is rendered. What the
     * checks expect still comes from the unchanged source.
     */
    BenchmarkRenders(BenchmarkSource source, MarkdownTheme base, UnaryOperator<String> change) {
        this.source = source;
        this.change = change;
        this.theme = MarkdownTheme.builder(base).imageResolver(images()).build();
        this.pinnedFonts = pinFonts(theme);
        this.pinnedFontsOnA5 = onA5(pinnedFonts);
    }

    /** An unknown address fails the render instead of being shown as alt text. */
    static ImageResolver images() {
        byte[] landscape = BenchmarkSource.resource("images/landscape.png");
        byte[] square = BenchmarkSource.resource("images/square.png");
        return address -> switch (address) {
            case LANDSCAPE_URL -> Optional.of(landscape);
            case SQUARE_URL -> Optional.of(square);
            default -> throw new IllegalArgumentException("no local image for " + address);
        };
    }

    /**
     * A different font can hide the spacing and overlap failures without fixing them, so the
     * checks for those use these families whatever the default theme uses.
     */
    private static MarkdownTheme pinFonts(MarkdownTheme base) {
        MarkdownTokens tokens = base.tokens();
        return MarkdownTheme.builder(base).tokens(tokens.withTypography(tokens.typography()
                .withBodyFamily(FontFamily.SANS)
                .withHeadingFamily(FontFamily.SANS)
                .withCodeFamily(FontFamily.MONO))).build();
    }

    /** The same margins and safety inset on a smaller page. */
    private static MarkdownTheme onA5(MarkdownTheme base) {
        MarkdownTokens tokens = base.tokens();
        PageTokens page = tokens.page();
        double narrower = page.pageSize().width() - A5.width();
        return MarkdownTheme.builder(base).tokens(tokens.withPage(new PageTokens(A5, page.margin(),
                page.contentWidth() - narrower, page.keepHeadingWithNext()))).build();
    }

    MarkdownTheme theme() {
        return theme;
    }

    /** The unchanged source of a part or of the whole document. */
    String source(int number) {
        return number == WHOLE ? source.whole() : source.parts().get(number);
    }

    /** The unchanged source from the line {@code from} up to the line {@code to}. Both must be unique. */
    String block(String from, String to) {
        return source.whole().substring(startOf(from), startOf(to));
    }

    private int startOf(String line) {
        int at = source.whole().indexOf("\n" + line + "\n");
        if (at < 0 || source.whole().indexOf("\n" + line + "\n", at + 1) >= 0) {
            throw new IllegalArgumentException("not a unique line: " + line);
        }
        return at + 1;
    }

    /** The given parts as PDF, with the default theme. */
    List<Rendering<PdfInk>> pdf(int... numbers) {
        return each(numbers, number -> pdf("default", theme, name(number) + " PDF", source(number)));
    }

    /** As {@link #pdf}, with the pinned font families. */
    List<Rendering<PdfInk>> pdfWithPinnedFonts(int... numbers) {
        return each(numbers, number -> pdf("pinned", pinnedFonts, name(number) + " PDF", source(number)));
    }

    /** As {@link #pdfWithPinnedFonts}, on A5 pages. */
    List<Rendering<PdfInk>> pdfWithPinnedFontsOnA5(int... numbers) {
        return each(numbers, number -> pdf("A5", pinnedFontsOnA5, name(number) + " PDF on A5", source(number)));
    }

    /** One block of the source as PDF, with the default theme. */
    List<Rendering<PdfInk>> pdfOfBlock(String name, String markdown) {
        return List.of(pdf("block", theme, name + " block PDF", markdown));
    }

    /** The given parts as DOCX, with the default theme. */
    List<Rendering<DocxXml>> docx(int... numbers) {
        return each(numbers, number -> docx("default", theme, name(number) + " DOCX", source(number)));
    }

    /** As {@link #docx}, with the pinned font families. */
    List<Rendering<DocxXml>> docxWithPinnedFonts(int... numbers) {
        return each(numbers, number -> docx("pinned", pinnedFonts, name(number) + " DOCX", source(number)));
    }

    /** One block of the source as DOCX, with the default theme. */
    List<Rendering<DocxXml>> docxOfBlock(String name, String markdown) {
        return List.of(docx("block", theme, name + " block DOCX", markdown));
    }

    private static String name(int number) {
        if (number == WHOLE) {
            return "whole document";
        }
        return number == 0 ? "text before section 1" : "section " + number;
    }

    private static <T> List<Rendering<T>> each(int[] numbers,
                                               IntFunction<Rendering<T>> rendering) {
        List<Rendering<T>> out = new ArrayList<>();
        for (int number : numbers) {
            out.add(rendering.apply(number));
        }
        return out;
    }

    private Rendering<PdfInk> pdf(String variant, MarkdownTheme with, String target, String markdown) {
        return cached(variant + " " + target, () -> Rendering.of(target, () -> new PdfInk(
                MarkdownComposer.create(with).render(change.apply(markdown)).toPdfBytes())));
    }

    private Rendering<DocxXml> docx(String variant, MarkdownTheme with, String target, String markdown) {
        return cached(variant + " " + target, () -> Rendering.of(target, () -> new DocxXml(
                MarkdownComposer.create(with).render(change.apply(markdown)).toDocxBytes())));
    }

    @SuppressWarnings("unchecked")
    private <T> Rendering<T> cached(String key, Supplier<Rendering<T>> render) {
        Rendering<?> known = cache.get(key);
        if (known == null) {
            known = render.get();
            cache.put(key, known);
        }
        return (Rendering<T>) known;
    }
}
