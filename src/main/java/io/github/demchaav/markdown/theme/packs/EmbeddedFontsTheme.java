package io.github.demchaav.markdown.theme.packs;

import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

/**
 * The default theme drawn in embedded fonts, so Cyrillic, Arabic and symbols such as
 * {@code ₴ ≤ ≥ ≠ → ←} are drawn in PDF and DOCX: Fira Sans for text and headings,
 * JetBrains Mono for code, with the default theme's colours, sizes and spacing.
 *
 * <p><strong>Requires {@code io.github.demchaav:graph-compose-fonts} on the runtime
 * classpath.</strong> This library declares that artifact optional; without it,
 * {@link #light()} and {@link #dark()} throw an {@link IllegalStateException} that names
 * it.</p>
 *
 * <p>Arabic is drawn in <em>Amiri</em>, from the same artifact (version 1.1.0 or later; with
 * an older one Arabic is drawn as {@code ?} and reported, as before): the theme registers Fira Sans
 * and JetBrains Mono with GraphCompose's font fallback chain (an engine API marked
 * {@code @Beta}), so a character those fonts lack is drawn in Amiri when Amiri has it, in the
 * same bold or italic face. The engine joins the letters and runs the words of a line right to
 * left; a paragraph, a heading or a table cell takes the direction of its first strong letter,
 * so one that opens with Arabic runs right to left and sits at the right edge. A line that
 * holds Arabic is taller (Amiri's line height: a body line about a third taller), and so is
 * a table row one of whose cells holds it. Text whose characters Fira Sans and JetBrains Mono
 * draw is drawn as without the chain; the few other characters Amiri has,
 * such as the primes {@code ′ ″} in text, the thin and other fixed-width spaces and a few
 * accented Latin letters, are drawn in Amiri too instead of {@code ?}. Footer text is drawn
 * without the chain, so Arabic there is still {@code ?} and reported. Japanese is in none of
 * these fonts: it is still drawn as {@code ?} and reported as a missing glyph.</p>
 *
 * <p>The chain lives in the theme's {@linkplain MarkdownTheme#fontFamilies() font families}: a
 * theme built on this one that registers its own Fira Sans or JetBrains Mono definition replaces
 * it, and keeps Arabic only if that definition has {@code withFallbacks(List.of(FontName.AMIRI))}
 * as well.</p>
 *
 * <p>The cost against the default theme: the fonts' line height is larger, so a body line
 * is about a fifth taller and a code line about three fifths taller, and a document takes
 * more pages. A PDF embeds the faces it draws; a DOCX embeds the faces it uses, which makes
 * the rendering benchmark's DOCX about 1.1 MB larger, and about 0.2 MB more for Amiri when a
 * document holds Arabic. A document that draws nothing in Amiri does not embed it.</p>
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
        // the tokens are built first: without the font artifact they refuse, naming it
        MarkdownTheme fonts = DefaultMarkdownTheme.of(tokens.withTypography(tokens.typography()
                .withBodyFamily(FontFamily.FIRA_SANS)
                .withHeadingFamily(FontFamily.FIRA_SANS)
                .withCodeFamily(FontFamily.MONO_JETBRAINS)));
        if (!amiriOpens()) {
            return fonts; // graph-compose-fonts 1.0.0 has no Amiri: Arabic stays reported as before
        }
        return MarkdownTheme.builder(fonts)
                .fontFamily(withArabic(FontName.FIRA_SANS))
                .fontFamily(withArabic(FontName.JETBRAINS_MONO))
                .build();
    }

    /** Whether Amiri's regular face is on the classpath; graph-compose-fonts ships it from 1.1.0. */
    private static boolean amiriOpens() {
        for (FontFamilyDefinition definition : DefaultFonts.googleFamilies()) {
            if (FontName.AMIRI.equals(definition.name()) && definition.fontSourceSet().isPresent()) {
                try (InputStream in = definition.fontSourceSet().get().regular().openStream()) {
                    return in != null && in.read() >= 0;
                } catch (IOException | RuntimeException missing) {
                    return false;
                }
            }
        }
        return false;
    }

    /** The bundled family, registered again with Amiri as its fallback. */
    private static FontFamilyDefinition withArabic(FontName font) {
        return DefaultFonts.googleFamilies().stream()
                .filter(definition -> font.equals(definition.name()))
                .findFirst()
                .orElseThrow(() -> new IllegalStateException("Bundled font '" + font.name()
                        + "' was not found. Add the io.github.demchaav:graph-compose-fonts dependency."))
                .withFallbacks(List.of(FontName.AMIRI));
    }
}
