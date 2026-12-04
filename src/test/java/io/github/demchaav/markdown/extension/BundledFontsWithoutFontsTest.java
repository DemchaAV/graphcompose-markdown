package io.github.demchaav.markdown.extension;

import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * {@link BundledFonts} without the {@code graph-compose-fonts} artifact: the test classpath has
 * it, so each case runs this library and the engine in a class loader that hides the
 * artifact's files. The loader defines this library's and the engine's classes itself, so no
 * cache of the test's own loader (a family already found, a font already opened) answers for it.
 */
class BundledFontsWithoutFontsTest {

    /** The start of the hidden artifact's jar name on the test classpath. */
    private static final String FONTS_JAR = "graph-compose-fonts-";
    /** The packages the isolated loader defines itself instead of asking its parent. */
    private static final List<String> OWN_PACKAGES = List.of("io.github.demchaav.markdown.", "com.demcha.compose.");

    @Test
    void theFontsAreOnTheTestClasspath() {
        // the other cases mean something only if the artifact they hide is really there
        assertThat(BundledFontsWithoutFontsTest.class.getClassLoader()
                .getResource("fonts/google/jetbrainsmono/JetBrainsMono-Regular.ttf"))
                .as("JetBrains Mono on the test classpath")
                .isNotNull()
                .asString().contains(FONTS_JAR);
    }

    @Test
    void theIsolatedLoaderHidesTheFonts() throws Throwable {
        try (WithoutFonts loader = new WithoutFonts()) {
            assertThat(loader.getResource("fonts/google/jetbrainsmono/JetBrainsMono-Regular.ttf")).isNull();
            assertThat(loader.loadClass(BundledFonts.class.getName()).getClassLoader()).isSameAs(loader);
            // a theme without a bundled font still builds there
            Object theme = loader.call(DefaultMarkdownTheme.class.getName(), "light");
            assertThat(theme.getClass().getClassLoader()).isSameAs(loader);
        }
    }

    @Test
    void jetBrainsMonoCodeNamesTheMissingArtifact() throws Throwable {
        try (WithoutFonts loader = new WithoutFonts()) {
            Object theme = loader.call(DefaultMarkdownTheme.class.getName(), "light");
            assertThatThrownBy(() -> loader.call(BundledFonts.class.getName(), "jetBrainsMonoCode", theme))
                    .isExactlyInstanceOf(IllegalStateException.class)
                    .hasMessage("Font family MONO_JETBRAINS is a bundled font from io.github.demchaav:graph-compose-fonts,"
                            + " whose font files are not on the runtime classpath; add that dependency to use it.")
                    // the cause is the engine's: the regular face's file is not found
                    .cause()
                    .isExactlyInstanceOf(IllegalArgumentException.class)
                    .hasMessageStartingWith(
                            "Bundled font resource not found: /fonts/google/jetbrainsmono/JetBrainsMono-Regular.ttf.");
        }
    }

    /**
     * Defines this library's and the engine's classes from the test classpath itself and hides
     * every resource of the fonts artifact; everything else comes from the test's loader.
     */
    private static final class WithoutFonts extends ClassLoader implements AutoCloseable {

        private final ClassLoader previousContext = Thread.currentThread().getContextClassLoader();

        WithoutFonts() {
            super("without-graph-compose-fonts", BundledFontsWithoutFontsTest.class.getClassLoader());
            // code that looks resources up through the context loader must not find the fonts either
            Thread.currentThread().setContextClassLoader(this);
        }

        /** Calls a public static method; an exception it throws is rethrown as it is. */
        Object call(String type, String method, Object... arguments) throws Throwable {
            Class<?> owner = loadClass(type);
            for (java.lang.reflect.Method candidate : owner.getMethods()) {
                if (candidate.getName().equals(method) && candidate.getParameterCount() == arguments.length) {
                    try {
                        return candidate.invoke(null, arguments);
                    } catch (InvocationTargetException thrown) {
                        throw thrown.getCause();
                    }
                }
            }
            throw new NoSuchMethodException(type + "." + method);
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (OWN_PACKAGES.stream().noneMatch(name::startsWith)) {
                return super.loadClass(name, resolve);
            }
            synchronized (getClassLoadingLock(name)) {
                Class<?> type = findLoadedClass(name);
                if (type == null) {
                    type = define(name);
                }
                if (resolve) {
                    resolveClass(type);
                }
                return type;
            }
        }

        private Class<?> define(String name) throws ClassNotFoundException {
            URL url = getParent().getResource(name.replace('.', '/') + ".class");
            if (url == null || hidden(url)) {
                throw new ClassNotFoundException(name);
            }
            try (InputStream in = url.openStream()) {
                byte[] bytes = in.readAllBytes();
                return defineClass(name, bytes, 0, bytes.length);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        @Override
        public URL getResource(String name) {
            URL url = super.getResource(name);
            return url == null || hidden(url) ? null : url;
        }

        @Override
        public Enumeration<URL> getResources(String name) throws IOException {
            List<URL> shown = Collections.list(super.getResources(name));
            shown.removeIf(WithoutFonts::hidden);
            return Collections.enumeration(shown);
        }

        @Override
        public InputStream getResourceAsStream(String name) {
            URL url = getResource(name);
            try {
                return url == null ? null : url.openStream();
            } catch (IOException e) {
                return null;
            }
        }

        /** Whether the resource is inside the fonts jar: its file name, not any folder on the path. */
        private static boolean hidden(URL url) {
            String path = url.toString();
            int jar = path.indexOf(".jar!/");
            return jar >= 0 && path.substring(path.lastIndexOf('/', jar) + 1).startsWith(FONTS_JAR);
        }

        @Override
        public void close() {
            Thread.currentThread().setContextClassLoader(previousContext);
        }
    }
}
