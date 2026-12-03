package io.github.demchaav.markdown.theme.tokens;

import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Refuses a bundled {@link FontFamily} whose font files are not on the classpath.
 *
 * <p>Without the {@code graph-compose-fonts} artifact a PDF render fails with the engine's
 * error, but a DOCX is written naming a font it cannot embed, so Word draws another one. The
 * check runs when {@link TypographyTokens} are built, before either backend, and opens the
 * family's regular face from the bundled fonts; once it has opened, the family is not checked
 * again. A family the user registers under the same name is not consulted: the tokens cannot see
 * the theme's font registrations.</p>
 */
final class BundledFontCheck {

    /** The artifact that ships the bundled fonts. */
    static final String ARTIFACT = "io.github.demchaav:graph-compose-fonts";

    private static final Set<FontFamily> AVAILABLE = ConcurrentHashMap.newKeySet();

    private BundledFontCheck() {
    }

    /**
     * Returns normally when {@code family} is base-14 or its bundled font file opens.
     *
     * @param family the family a theme names
     * @throws IllegalStateException when the family is bundled and its font file is not on the classpath
     */
    static void requireAvailable(FontFamily family) {
        if (!family.bundled() || AVAILABLE.contains(family)) {
            return;
        }
        Problem problem = open(family.resolve(false, false));
        if (problem != null) {
            throw new IllegalStateException("Font family " + family.name() + " is a bundled font from "
                    + ARTIFACT + ", whose font files are not on the runtime classpath; add that dependency"
                    + " to use it.", problem.cause());
        }
        AVAILABLE.add(family);
    }

    /** Why a family's regular face did not open; {@code cause} is the engine's error, if it gave one. */
    private record Problem(Exception cause) {
    }

    /** Opens the regular face; returns {@code null} when it opened. */
    private static Problem open(FontName font) {
        for (FontFamilyDefinition definition : DefaultFonts.bundledFamilies()) {
            if (font.equals(definition.name()) && definition.fontSourceSet().isPresent()) {
                try (InputStream in = definition.fontSourceSet().get().regular().openStream()) {
                    return in != null && in.read() >= 0 ? null : new Problem(null);
                } catch (IOException | RuntimeException missing) {
                    return new Problem(missing);
                }
            }
        }
        return new Problem(null);
    }
}
