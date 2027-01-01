package io.github.demchaav.markdown.composer;

import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.AcademicTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Which fallback chains a PDF session gets: each chain keeps the bundled families whose regular
 * face opens, so an older or partial {@code graph-compose-fonts} keeps what it has and no
 * artifact gives no chain at all; and a theme's own family of a standard name is left alone.
 */
class PdfFallbacksTest {

    /** Cyrillic in Helvetica and Times, and Arabic, which only Amiri has. */
    private static final String TEXT = "Текст عربي\n";

    @Test
    void everyBundledFamilyOfTheChainsOpensOnTheTestClasspath() {
        for (FontName font : List.of(FontName.FIRA_SANS, FontName.TINOS, FontName.COUSINE, FontName.AMIRI)) {
            assertThat(MarkdownComposer.PdfFallbacks.opens(font)).as(font.name()).isTrue();
        }
        assertThat(MarkdownComposer.PdfFallbacks.opens(FontName.HELVETICA)).as("a standard font has no file").isFalse();
    }

    @Test
    void eachStandardFamilyFallsBackToItsBundledFamilyThenAmiri() {
        assertThat(chains(MarkdownComposer.PdfFallbacks.families(font -> true))).containsExactly(
                "Helvetica -> [Fira Sans, Amiri]",
                "Times-Roman -> [Tinos, Amiri]",
                "Courier -> [Cousine, Amiri]");
    }

    @Test
    void aChainKeepsTheFamiliesThatOpen() {
        // graph-compose-fonts 1.0.0 has no Amiri
        assertThat(chains(MarkdownComposer.PdfFallbacks.families(font -> !font.equals(FontName.AMIRI))))
                .containsExactly("Helvetica -> [Fira Sans]", "Times-Roman -> [Tinos]", "Courier -> [Cousine]");
        assertThat(chains(MarkdownComposer.PdfFallbacks.families(font -> font.equals(FontName.AMIRI))))
                .containsExactly("Helvetica -> [Amiri]", "Times-Roman -> [Amiri]", "Courier -> [Amiri]");
        assertThat(MarkdownComposer.PdfFallbacks.families(font -> false)).as("nothing opens").isEmpty();
    }

    @Test
    void withNoChainTheThemeItselfIsUsed() {
        MarkdownTheme theme = DefaultMarkdownTheme.light();
        assertThat(MarkdownComposer.PdfFallbacks.addTo(theme, List.of())).isSameAs(theme);
    }

    @Test
    void aThemesOwnFamilyOfAStandardNameIsKept() {
        FontFamilyDefinition own = DefaultFonts.standardFamilies().stream()
                .filter(d -> d.name().sameFamily(FontName.TIMES_ROMAN)).findFirst().orElseThrow();
        MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light()).fontFamily(own).build();

        MarkdownTheme pdf = MarkdownComposer.PdfFallbacks.addTo(theme,
                MarkdownComposer.PdfFallbacks.families(font -> true));

        assertThat(pdf.fontFamilies()).as("the theme's Times, then the chains of the two it does not register")
                .extracting(d -> d.name().name() + " " + d.fallbacks().size())
                .containsExactly("Times-Roman 0", "Helvetica 2", "Courier 2");
        assertThat(pdf.fontFamilies().get(0)).isSameAs(own);
    }

    // ------------------------------------------------------------------ older, partial or no artifact

    @Test
    void withoutAmiriCyrillicIsStillDrawnAndArabicReported() throws Exception {
        try (Hiding loader = new Hiding(false, "fonts/google/amiri/")) {
            for (String theme : List.of("default", "academic")) {
                assertThat(loader.call("render", theme)).as(theme)
                        .isEqualTo("missing=[0x628, 0x631, 0x639, 0x64a] cyrillicDrawn=true");
            }
        }
    }

    @Test
    void withoutTinosTimesStillFallsBackToAmiri() throws Exception {
        try (Hiding loader = new Hiding(false, "fonts/google/tinos/")) {
            assertThat(loader.call("chains")).isEqualTo(
                    "[Helvetica -> [Fira Sans, Amiri], Times-Roman -> [Amiri], Courier -> [Cousine, Amiri]]");
            assertThat((String) loader.call("render", "default")).isEqualTo("missing=[] cyrillicDrawn=true");
        }
    }

    @Test
    void aFamilyMissingOneFaceIsLeftOutSoBoldTextStillRenders() throws Exception {
        try (Hiding loader = new Hiding(false, "fonts/google/firasans/FiraSans-Bold.ttf")) {
            assertThat(loader.call("chains")).isEqualTo(
                    "[Helvetica -> [Amiri], Times-Roman -> [Tinos, Amiri], Courier -> [Cousine, Amiri]]");
            assertThat((String) loader.call("renderBold")).isEqualTo("missing=[0x416, 0x43a, 0x443] rendered=true");
        }
    }

    @Test
    void withoutTheArtifactNothingIsAddedAndCyrillicIsReportedAsBefore() throws Exception {
        try (Hiding loader = new Hiding(true)) {
            assertThat(loader.call("chains")).isEqualTo("[]");
            assertThat(loader.call("sameTheme")).isEqualTo(true);
            assertThat((String) loader.call("render", "default"))
                    .isEqualTo("missing=[0x422, 0x435, 0x43a, 0x441, 0x442, 0x628, 0x631, 0x639, 0x64a]"
                            + " cyrillicDrawn=false");
        }
    }

    /** Runs inside a class loader that hides some or all of the font artifact. */
    public static final class Probe {
        private Probe() {
        }

        /** @return the chains a PDF gets there */
        public static String chains() {
            return PdfFallbacksTest.chains(MarkdownComposer.PdfFallbacks.families(MarkdownComposer.PdfFallbacks::opens))
                    .toString();
        }

        /** @return whether the default theme is used for a PDF as it is */
        public static Boolean sameTheme() {
            MarkdownTheme theme = DefaultMarkdownTheme.light();
            return MarkdownComposer.PdfFallbacks.addTo(theme) == theme;
        }

        /** @return the code points reported missing in {@link #TEXT}, and whether the PDF draws its Cyrillic word */
        public static String render(String theme) throws IOException {
            MarkdownTheme chosen = theme.equals("academic") ? AcademicTheme.light() : DefaultMarkdownTheme.light();
            MarkdownComposer.Rendered rendered = MarkdownComposer.create(chosen).render(TEXT);
            Set<String> missing = new TreeSet<>();
            for (MarkdownDiagnostic diagnostic : rendered.diagnostics()) {
                if (diagnostic instanceof MissingGlyph glyph) {
                    missing.add("0x" + Integer.toHexString(glyph.codePoint()));
                }
            }
            try (PDDocument document = Loader.loadPDF(rendered.toPdfBytes())) {
                boolean cyrillic = new PDFTextStripper().getText(document).contains("Текст");
                return "missing=" + missing + " cyrillicDrawn=" + cyrillic;
            }
        }

        /** @return the code points reported missing in bold Cyrillic, and whether its PDF is written */
        public static String renderBold() {
            MarkdownComposer.Rendered rendered = MarkdownComposer.create(DefaultMarkdownTheme.light())
                    .render("**Жук** plain\n");
            Set<String> missing = new TreeSet<>();
            for (MarkdownDiagnostic diagnostic : rendered.diagnostics()) {
                if (diagnostic instanceof MissingGlyph glyph) {
                    missing.add("0x" + Integer.toHexString(glyph.codePoint()));
                }
            }
            return "missing=" + missing + " rendered=" + (rendered.toPdfBytes().length > 0);
        }
    }

    private static List<String> chains(List<FontFamilyDefinition> families) {
        return families.stream().map(d -> d.name().name() + " -> "
                + d.fallbacks().stream().map(FontName::name).collect(Collectors.toList())).toList();
    }

    /**
     * This test's class path, loading every class itself, without the font artifact or without
     * some of its resources.
     */
    private static final class Hiding extends URLClassLoader {

        private final List<String> hidden;
        private final ClassLoader previousContext = Thread.currentThread().getContextClassLoader();

        /**
         * @param wholeArtifact leave the font artifact off the class path
         * @param hidden        resource paths to hide, by prefix: a folder or a file; each must
         *                      exist on the test's own class path
         */
        Hiding(boolean wholeArtifact, String... hidden) throws IOException {
            super(classPath(wholeArtifact), ClassLoader.getPlatformClassLoader());
            this.hidden = List.of(hidden);
            for (String path : hidden) {
                assertThat(PdfFallbacksTest.class.getClassLoader().getResource(path)).as(path + " exists").isNotNull();
                assertThat(getResource(path)).as(path + " is hidden").isNull();
            }
            assertThat(getResource("fonts/google/firasans/FiraSans-Regular.ttf")).as("Fira Sans")
                    .matches(url -> (url == null) == wholeArtifact);
            // set last, so a failed check above leaves the thread as it was
            Thread.currentThread().setContextClassLoader(this);
        }

        private static URL[] classPath(boolean withoutArtifact) throws IOException {
            List<URL> urls = new ArrayList<>();
            boolean found = false;
            for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
                if (entry.isBlank()) {
                    continue;
                }
                boolean fonts = Paths.get(entry).getFileName().toString().startsWith("graph-compose-fonts");
                found |= fonts;
                if (!(fonts && withoutArtifact)) {
                    urls.add(Paths.get(entry).toUri().toURL());
                }
            }
            assertThat(found).as("the class path lists the font artifact").isTrue();
            return urls.toArray(URL[]::new);
        }

        @Override
        public URL findResource(String name) {
            return hidden(name) ? null : super.findResource(name);
        }

        @Override
        public Enumeration<URL> findResources(String name) throws IOException {
            return hidden(name) ? Collections.emptyEnumeration() : super.findResources(name);
        }

        private boolean hidden(String name) {
            String path = name.startsWith("/") ? name.substring(1) : name;
            return hidden.stream().anyMatch(path::startsWith);
        }

        /** Calls a public static method of {@link Probe} in this loader, rethrowing what it throws. */
        Object call(String method, Object... args) throws Exception {
            Class<?> probe = Class.forName(Probe.class.getName(), true, this);
            assertThat(probe.getClassLoader()).isSameAs(this);
            Class<?>[] types = new Class<?>[args.length];
            for (int i = 0; i < args.length; i++) {
                types[i] = args[i].getClass();
            }
            try {
                return probe.getMethod(method, types).invoke(null, args);
            } catch (InvocationTargetException thrown) {
                if (thrown.getCause() instanceof Exception exception) {
                    throw exception;
                }
                throw thrown;
            }
        }

        @Override
        public void close() throws IOException {
            Thread.currentThread().setContextClassLoader(previousContext);
            super.close();
        }
    }
}
