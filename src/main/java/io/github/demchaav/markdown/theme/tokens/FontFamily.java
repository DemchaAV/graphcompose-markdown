package io.github.demchaav.markdown.theme.tokens;

import com.demcha.compose.font.FontName;

/**
 * A logical font family that resolves to a concrete {@link FontName} for any
 * bold/italic combination.
 *
 * <p>The three standard families map onto the PDF base-14 fonts, so the default theme
 * needs no bundled font artifact. Renderers pass the base family font
 * ({@code resolve(false, false)}) alongside {@code DocumentTextDecoration} (BOLD / ITALIC /
 * BOLD_ITALIC), matching GraphCompose 2.5+'s decoration-driven face selection across PDF and
 * semantic backends; {@link #resolve(boolean, boolean)} stays available for callers that need
 * the explicit base-14 face alias.</p>
 *
 * <p>The base-14 fonts draw Latin text only. When the optional
 * {@code io.github.demchaav:graph-compose-fonts} artifact is on the classpath, a PDF draws a
 * character they lack in a bundled font, in the same bold or italic face: {@link #SANS}
 * (Helvetica) in Fira Sans, {@link #SERIF} (Times) in Tinos, {@link #MONO} (Courier) in
 * Cousine, and each of them then in Amiri, for Arabic (Amiri comes with version 1.1.0 of the
 * artifact; with an older one Arabic stays {@code ?} and reported). Cousine has Courier's fixed
 * width, so code columns stay aligned. Text the base-14 fonts draw is written as without the artifact,
 * and no bundled font is embedded for it; a line that holds a fallback font takes that font's
 * line height (in the default theme a body line with Cyrillic is about 3 pt taller, one with
 * Arabic about 9 pt). Footer text and a DOCX get no fallback: the footer still draws
 * {@code ?}, and Word chooses the font for a character the theme's font lacks. What no font
 * has, such as Japanese, is still drawn as
 * {@code ?} and reported. A theme that registers a family named Helvetica, Times-Roman or
 * Courier itself ({@link io.github.demchaav.markdown.theme.MarkdownTheme.Builder#fontFamily})
 * keeps its own definition, fallback chain included.</p>
 *
 * <p>The other families are bundled fonts from the {@code io.github.demchaav:graph-compose-fonts}
 * artifact, which this library declares optional: add that dependency to use them. GraphCompose
 * registers its bundled families in every document itself, so a theme only names the family.
 * Without the artifact, {@link TypographyTokens} that name such a family cannot be built: they
 * throw an {@link IllegalStateException} that names the artifact. A PDF embeds the faces it
 * draws, and a DOCX embeds the faces it uses.</p>
 */
public enum FontFamily {

    /** Sans-serif (Helvetica family). */
    SANS(false, FontName.HELVETICA, FontName.HELVETICA_BOLD, FontName.HELVETICA_OBLIQUE,
            FontName.HELVETICA_BOLD_OBLIQUE),
    /** Serif (Times family). */
    SERIF(false, FontName.TIMES_ROMAN, FontName.TIMES_BOLD, FontName.TIMES_ITALIC, FontName.TIMES_BOLD_ITALIC),
    /** Monospace (Courier family) — used for code. */
    MONO(false, FontName.COURIER, FontName.COURIER_BOLD, FontName.COURIER_OBLIQUE, FontName.COURIER_BOLD_OBLIQUE),
    /**
     * JetBrains Mono — a bundled monospace font, not base-14; needs
     * {@code io.github.demchaav:graph-compose-fonts} on the runtime classpath. Draws Latin,
     * the basic Cyrillic letters U+0400–U+045F except {@code Ѐ Ѝ ѐ ѝ}, plus {@code Ґ ґ} (so
     * Russian, Ukrainian and Belarusian; 30 of the 160 code points U+0460–U+04FF), modern Greek
     * U+0384–U+03CE (not the archaic and Coptic letters), and symbols such as
     * {@code ₴ ≤ ≥ ≠ → ←}, in all four faces of {@code graph-compose-fonts} 1.1.0. Bold and
     * italic resolve to the same family name: the engine selects the face from the text
     * decoration.
     */
    MONO_JETBRAINS(true, FontName.JETBRAINS_MONO),
    /**
     * Fira Sans — a bundled sans-serif font, not base-14; needs
     * {@code io.github.demchaav:graph-compose-fonts} on the runtime classpath. Draws Latin,
     * Cyrillic and Greek, and symbols such as {@code ₴ ≤ ≥ ≠ → ←}, in all four faces. Bold and
     * italic resolve to the same family name: the engine selects the face from the text
     * decoration.
     *
     * @since 0.6.0
     */
    FIRA_SANS(true, FontName.FIRA_SANS),
    /**
     * Lato — a bundled sans-serif font, not base-14; needs
     * {@code io.github.demchaav:graph-compose-fonts} on the runtime classpath. Draws Latin,
     * Cyrillic and Greek, and symbols such as {@code ₴ ≤ ≥ ≠ → ←}, in all four faces. Bold and
     * italic resolve to the same family name: the engine selects the face from the text
     * decoration.
     *
     * @since 0.6.0
     */
    LATO(true, FontName.LATO);

    private final boolean bundled;
    private final FontName regular;
    private final FontName bold;
    private final FontName italic;
    private final FontName boldItalic;

    /** A bundled family: one name for every face. */
    FontFamily(boolean bundled, FontName family) {
        this(bundled, family, family, family, family);
    }

    FontFamily(boolean bundled, FontName regular, FontName bold, FontName italic, FontName boldItalic) {
        this.bundled = bundled;
        this.regular = regular;
        this.bold = bold;
        this.italic = italic;
        this.boldItalic = boldItalic;
    }

    /** Whether the family comes from the optional {@code graph-compose-fonts} artifact. */
    boolean bundled() {
        return bundled;
    }

    /**
     * Resolves the concrete font for the requested weight/slant combination.
     *
     * @param bold   whether bold is requested
     * @param italic whether italic is requested
     * @return the matching {@link FontName}
     */
    public FontName resolve(boolean bold, boolean italic) {
        if (bold && italic) {
            return boldItalic;
        }
        if (bold) {
            return this.bold;
        }
        if (italic) {
            return this.italic;
        }
        return regular;
    }
}
