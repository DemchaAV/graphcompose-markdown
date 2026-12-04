package io.github.demchaav.markdown.theme.packs;

import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;

/**
 * The default theme drawn in embedded fonts, so Cyrillic and symbols such as
 * {@code ₴ ≤ ≥ ≠ → ←} are drawn in PDF and DOCX: Fira Sans for text and headings,
 * JetBrains Mono for code, with the default theme's colours, sizes and spacing.
 *
 * <p><strong>Requires {@code io.github.demchaav:graph-compose-fonts} on the runtime
 * classpath.</strong> This library declares that artifact optional; without it,
 * {@link #light()} and {@link #dark()} throw an {@link IllegalStateException} that names
 * it. Arabic and Japanese are not in these fonts.</p>
 *
 * <p>The cost against the default theme: the fonts' line height is larger, so a body line
 * is about a fifth taller and a code line about three fifths taller, and a document takes
 * more pages. A PDF embeds the faces it draws; a DOCX embeds the faces it uses, which makes
 * the rendering benchmark's DOCX about 1.1 MB larger.</p>
 *
 * @since 0.6.0
 */
public final class EmbeddedFontsTheme {

    private EmbeddedFontsTheme() {
    }

    /**
     * The light variant: the default light theme in Fira Sans and JetBrains Mono.
     *
     * @return a new theme instance
     * @throws IllegalStateException when {@code graph-compose-fonts} is not on the classpath
     */
    public static MarkdownTheme light() {
        return embedded(DefaultMarkdownTheme.light());
    }

    /**
     * The dark variant: the default dark theme in Fira Sans and JetBrains Mono.
     *
     * @return a new theme instance
     * @throws IllegalStateException when {@code graph-compose-fonts} is not on the classpath
     */
    public static MarkdownTheme dark() {
        return embedded(DefaultMarkdownTheme.dark());
    }

    private static MarkdownTheme embedded(MarkdownTheme base) {
        MarkdownTokens tokens = base.tokens();
        return DefaultMarkdownTheme.of(tokens.withTypography(tokens.typography()
                .withBodyFamily(FontFamily.FIRA_SANS)
                .withHeadingFamily(FontFamily.FIRA_SANS)
                .withCodeFamily(FontFamily.MONO_JETBRAINS)));
    }
}
