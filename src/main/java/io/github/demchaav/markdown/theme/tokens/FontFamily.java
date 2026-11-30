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
 */
public enum FontFamily {

    /** Sans-serif (Helvetica family). */
    SANS(FontName.HELVETICA, FontName.HELVETICA_BOLD, FontName.HELVETICA_OBLIQUE, FontName.HELVETICA_BOLD_OBLIQUE),
    /** Serif (Times family). */
    SERIF(FontName.TIMES_ROMAN, FontName.TIMES_BOLD, FontName.TIMES_ITALIC, FontName.TIMES_BOLD_ITALIC),
    /** Monospace (Courier family) — used for code. */
    MONO(FontName.COURIER, FontName.COURIER_BOLD, FontName.COURIER_OBLIQUE, FontName.COURIER_BOLD_OBLIQUE),
    /**
     * JetBrains Mono — a bundled font, not base-14. Requires the
     * {@code graph-compose-fonts} artifact on the classpath and the family
     * registered into the session (see {@code BundledFonts}). Bold/italic resolve
     * to the same logical family name; the engine selects the weight from the
     * registered source set, so this is intended for code (regular weight).
     */
    MONO_JETBRAINS(FontName.JETBRAINS_MONO, FontName.JETBRAINS_MONO, FontName.JETBRAINS_MONO, FontName.JETBRAINS_MONO);

    private final FontName regular;
    private final FontName bold;
    private final FontName italic;
    private final FontName boldItalic;

    FontFamily(FontName regular, FontName bold, FontName italic, FontName boldItalic) {
        this.regular = regular;
        this.bold = bold;
        this.italic = italic;
        this.boldItalic = boldItalic;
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
