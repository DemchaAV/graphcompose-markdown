package io.github.demchaav.markdown.extension;

import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;

/**
 * Opt-in helpers for the bundled fonts shipped by the {@code graph-compose-fonts}
 * artifact. The default theme uses only the PDF base-14 fonts, so it needs no font
 * dependency; call {@link #jetBrainsMonoCode(MarkdownTheme)} to give any theme a
 * richer code font while it keeps its own text font. For text and headings in an embedded font as well, use
 * {@link io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme}, or name
 * {@link FontFamily#FIRA_SANS} or {@link FontFamily#LATO} in the theme's
 * {@link io.github.demchaav.markdown.theme.tokens.TypographyTokens}.
 *
 * <p><strong>Requires {@code io.github.demchaav:graph-compose-fonts} on the runtime
 * classpath.</strong> This library declares that artifact {@code optional}, so a
 * consumer that calls {@code BundledFonts} must add the dependency themselves.
 * Without it, {@link #jetBrainsMonoCode(MarkdownTheme)} throws an
 * {@link IllegalStateException} that names the artifact, rather than letting a render
 * fail later or a DOCX name a font it cannot embed.</p>
 *
 * <pre>{@code
 * MarkdownTheme theme = BundledFonts.jetBrainsMonoCode(DefaultMarkdownTheme.light());
 * MarkdownComposer.create(theme).render(md).writePdf(out);
 * }</pre>
 */
public final class BundledFonts {

    private BundledFonts() {
    }

    /**
     * Returns a copy of {@code base} that renders code in <em>JetBrains Mono</em>:
     * the code token family is switched to {@link FontFamily#MONO_JETBRAINS}, and the
     * family's definition is added to the theme's
     * {@linkplain MarkdownTheme#fontFamilies() font families}. Body and heading fonts are
     * left untouched. Bold and italic code resolve to the same family name: the engine
     * selects the face from the text's decoration.
     *
     * @param base the theme to upgrade
     * @return a new theme that renders code in JetBrains Mono
     * @throws IllegalStateException if {@code io.github.demchaav:graph-compose-fonts} is not
     *                               on the runtime classpath; the message names it
     */
    public static MarkdownTheme jetBrainsMonoCode(MarkdownTheme base) {
        return withBundledCodeFont(base, FontName.JETBRAINS_MONO, FontFamily.MONO_JETBRAINS);
    }

    private static MarkdownTheme withBundledCodeFont(MarkdownTheme base, FontName font, FontFamily family) {
        FontFamilyDefinition definition = bundledFamily(font);
        MarkdownTokens tokens = base.tokens();
        MarkdownTokens richTokens = tokens.withTypography(tokens.typography().withCodeFamily(family));
        return MarkdownTheme.builder(base)
                .tokens(richTokens)
                .fontFamily(definition)
                .build();
    }

    private static FontFamilyDefinition bundledFamily(FontName font) {
        return DefaultFonts.googleFamilies().stream()
                .filter(def -> font.equals(def.name()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException(
                        "Bundled font '" + font.name() + "' was not found. Add the "
                                + "io.github.demchaav:graph-compose-fonts dependency to use BundledFonts."));
    }
}
