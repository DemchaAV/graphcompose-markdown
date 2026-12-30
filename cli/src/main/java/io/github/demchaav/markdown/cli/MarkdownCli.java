package io.github.demchaav.markdown.cli;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.ClippedContent;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.extension.BundledFonts;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.extension.EmojiResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.AcademicTheme;
import io.github.demchaav.markdown.theme.packs.BusinessReportTheme;
import io.github.demchaav.markdown.theme.packs.GitHubTheme;
import io.github.demchaav.markdown.theme.packs.MinimalTheme;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Option;
import picocli.CommandLine.Parameters;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.Callable;

/**
 * Command-line front end: render a Markdown file (or stdin) to a themed PDF or DOCX (beta).
 * A thin wrapper over {@link MarkdownComposer} — all rendering is the library; this class only
 * parses arguments, wires the chosen theme / resolvers, and writes the output.
 */
@Command(
        name = "gcmd",
        mixinStandardHelpOptions = true,
        versionProvider = MarkdownCli.ModuleVersionProvider.class,
        sortOptions = false,
        description = "Render a Markdown file to a themed PDF or DOCX (beta) (powered by graph-compose-markdown).")
public final class MarkdownCli implements Callable<Integer> {

    /** At most this many diagnostics are printed; the rest are counted. */
    private static final int MAX_LISTED = 20;

    private enum OutputFormat {
        PDF(".pdf"),
        DOCX(".docx");

        final String extension;

        OutputFormat(String extension) {
            this.extension = extension;
        }
    }

    @Parameters(index = "0", paramLabel = "INPUT",
            description = "Markdown file to render, or '-' to read from standard input.")
    private String input;

    @Option(names = {"-o", "--output"}, paramLabel = "FILE",
            description = "Output file path, or '-' to write to standard output. "
                    + "Default: the input name with a .pdf (or .docx) extension (out.pdf / out.docx for stdin).")
    private Path output;

    @Option(names = {"-f", "--format"}, paramLabel = "FORMAT",
            description = "Output format: pdf (default) or docx (beta). "
                    + "If omitted, inferred from the output file extension (.docx -> docx, otherwise pdf).")
    private String format;

    @Option(names = {"-t", "--theme"}, paramLabel = "NAME", defaultValue = "light",
            description = "Theme: light, dark, github-light, github-dark, academic, minimal, business. Default: light.")
    private String themeName;

    @Option(names = {"-i", "--images"}, paramLabel = "DIR",
            description = "Base directory for relative image paths. Default: the input file's directory.")
    private Path imagesDir;

    @Option(names = {"-e", "--emoji"}, paramLabel = "DIR",
            description = "Directory of emoji PNGs named <shortcode>.png; enables :shortcode: inline images. "
                    + "A file that is empty or not a picture is shown as if it were missing, "
                    + "reported as an unavailable image, and refused by --strict.")
    private Path emojiDir;

    @Option(names = {"--mono-jetbrains"},
            description = "Render code in the bundled JetBrains Mono font (bundled in this CLI).")
    private boolean monoJetbrains;

    @Option(names = {"--strict"},
            description = "Fail on unsupported Markdown, unavailable images, characters the output "
                    + "would lose, content a PDF page would cut off at its bottom edge, or a DOCX that "
                    + "would be written without page layout, instead of degrading gracefully; no output "
                    + "is written.")
    private boolean strict;

    @Override
    public Integer call() throws Exception {
        boolean stdin = "-".equals(input);
        Path inputPath = stdin ? null : Path.of(input);
        if (!stdin && !Files.isRegularFile(inputPath)) {
            System.err.println("error: input file not found: " + input);
            return 2;
        }

        MarkdownTheme base = resolveTheme(themeName);
        if (base == null) {
            System.err.println("error: unknown theme '" + themeName + "'. Valid: "
                    + "light, dark, github-light, github-dark, academic, minimal, business.");
            return 2;
        }

        OutputFormat outputFormat = resolveFormat(format, output);
        if (outputFormat == null) {
            System.err.println("error: unknown format '" + format + "'. Valid: pdf, docx (beta).");
            return 2;
        }

        String markdown;
        try {
            markdown = stdin
                    ? new String(System.in.readAllBytes(), StandardCharsets.UTF_8)
                    : Files.readString(inputPath, StandardCharsets.UTF_8);
        } catch (IOException e) {
            // A file that is not valid UTF-8 (a Windows ANSI / UTF-16 / BOM file, say) makes
            // the strict decoder throw MalformedInputException; report it cleanly as an input
            // error (exit 2) instead of leaking the decoder's stack trace.
            System.err.println("error: cannot read " + (stdin ? "<stdin>" : input) + " as UTF-8: "
                    + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            return 2;
        }

        boolean toStdout = output != null && "-".equals(output.toString());
        Path imgBase = imagesDir != null ? imagesDir
                : (inputPath != null && inputPath.toAbsolutePath().getParent() != null
                        ? inputPath.toAbsolutePath().getParent() : Path.of("."));

        var themeBuilder = MarkdownTheme.builder(base).imageResolver(new DefaultImageResolver(imgBase));
        if (emojiDir != null) {
            themeBuilder.emojiResolver(fileEmojiResolver(emojiDir));
        }
        MarkdownTheme theme = themeBuilder.build();
        if (monoJetbrains) {
            theme = BundledFonts.jetBrainsMonoCode(theme);
        }

        MarkdownComposer composer = MarkdownComposer.builder().theme(theme).strictMode(strict).build();

        // The status line always goes to stderr, so stdout can carry the raw document bytes for piping.
        String formatNote = outputFormat == OutputFormat.DOCX ? " [docx beta]" : "";
        if (toStdout) {
            MarkdownComposer.Rendered rendered;
            try {
                rendered = composer.render(markdown);
                if (outputFormat == OutputFormat.DOCX) {
                    rendered.writeDocx(System.out);
                } else {
                    rendered.writePdf(System.out);
                }
                System.out.flush();
            } catch (MarkdownDiagnosticsException e) {
                return strictModeFailure(e);
            } catch (Exception e) {
                return renderFailure(e);
            }
            System.err.println("Rendered " + (stdin ? "<stdin>" : input) + " -> <stdout>" + formatNote);
            printWarnings(rendered, outputFormat);
            return 0;
        }

        Path out = output != null ? output : defaultOutput(stdin, inputPath, outputFormat);
        MarkdownComposer.Rendered rendered;
        try {
            rendered = composer.render(markdown);
        } catch (MarkdownDiagnosticsException e) {
            return strictModeFailure(e);
        } catch (Exception e) {
            return renderFailure(e);
        }

        // The output's missing directories are made only once the document has rendered, and
        // removed again if writing it fails: strict mode can still refuse the document at this
        // point (writePdf / writeDocx check the characters the output would lose, and writeDocx
        // the page layout, before the engine writes, and the engine needs the directory to
        // exist), and a refused or failed run must leave nothing behind.
        List<Path> created = createMissingDirectories(out.toAbsolutePath().normalize().getParent());
        boolean written = false;
        try {
            if (outputFormat == OutputFormat.DOCX) {
                rendered.writeDocx(out);
            } else {
                rendered.writePdf(out);
            }
            written = true;
        } catch (MarkdownDiagnosticsException e) {
            return strictModeFailure(e);
        } catch (Exception e) {
            return renderFailure(e);
        } finally {
            if (!written) {
                removeEmptyDirectories(created);
            }
        }

        System.err.println("Rendered " + (stdin ? "<stdin>" : input) + " -> " + out
                + " (" + Files.size(out) + " bytes)" + formatNote);
        printWarnings(rendered, outputFormat);
        return 0;
    }

    /**
     * Warns on stderr about what the written output does not keep as written: Markdown shown as
     * its source (raw HTML, formulas, Mermaid), then the characters it lost, then the content a PDF
     * page cut off, then a DOCX written without page layout. DOCX keeps the characters the PDF font
     * lacks and the whole of a row taller than a page, so a DOCX gets neither warning.
     */
    private static void printWarnings(MarkdownComposer.Rendered rendered, OutputFormat outputFormat) {
        List<MarkdownDiagnostic> found;
        try {
            found = rendered.diagnostics(); // kept from the PDF output; a DOCX builds it once more
        } catch (RuntimeException e) {
            System.err.println("warning: could not check the output for lost content: "
                    + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
            return;
        }
        List<MarkdownDiagnostic> lost = found.stream()
                .filter(d -> outputFormat != OutputFormat.DOCX
                        || !(d instanceof MissingGlyph || d instanceof ClippedContent))
                .toList();
        printList("warning: ", lost);
    }

    /** Strict mode refused the output before anything was written: list why, exit 1. */
    private static int strictModeFailure(MarkdownDiagnosticsException e) {
        List<MarkdownDiagnostic> problems = e.diagnostics();
        System.err.println("error: strict mode: " + problems.size()
                + (problems.size() == 1 ? " problem" : " problems"));
        printList("  ", problems);
        return 1;
    }

    /** Rendering or writing failed for another reason: say why, exit 1. */
    private static int renderFailure(Exception e) {
        System.err.println("error: failed to render: "
                + (e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName()));
        return 1;
    }

    /**
     * Creates {@code directory} and any missing ancestors.
     *
     * @return the directories this call created, deepest first; empty when none was missing
     * @throws IOException if a directory cannot be created (a file stands in its place, say);
     *                     the levels made before the failure are removed first
     */
    private static List<Path> createMissingDirectories(Path directory) throws IOException {
        List<Path> missing = new ArrayList<>();
        for (Path dir = directory; dir != null && Files.notExists(dir); dir = dir.getParent()) {
            missing.add(dir);
        }
        if (!missing.isEmpty()) {
            try {
                Files.createDirectories(directory);
            } catch (IOException e) {
                removeEmptyDirectories(missing); // the levels made before the failure
                throw e;
            }
        }
        return missing;
    }

    /**
     * Removes the directories {@link #createMissingDirectories} made, deepest first, while they
     * are empty; a directory that has gained content is kept, and so are its ancestors.
     */
    private static void removeEmptyDirectories(List<Path> created) {
        for (Path dir : created) {
            try {
                Files.delete(dir);
            } catch (IOException e) {
                return;
            }
        }
    }

    /** Prints at most {@link #MAX_LISTED} diagnostics, then how many more there are. */
    private static void printList(String prefix, List<MarkdownDiagnostic> diagnostics) {
        diagnostics.stream().limit(MAX_LISTED).forEach(d -> System.err.println(prefix + d.message()));
        if (diagnostics.size() > MAX_LISTED) {
            System.err.println(prefix + "… and " + (diagnostics.size() - MAX_LISTED) + " more");
        }
    }

    private static OutputFormat resolveFormat(String explicitFormat, Path outputPath) {
        if (explicitFormat != null) {
            switch (explicitFormat.toLowerCase(Locale.ROOT)) {
                case "pdf":
                    return OutputFormat.PDF;
                case "docx":
                    return OutputFormat.DOCX;
                default:
                    return null;
            }
        }
        if (outputPath != null && !"-".equals(outputPath.toString())) {
            Path fileName = outputPath.getFileName();
            if (fileName != null) {
                String lower = fileName.toString().toLowerCase(Locale.ROOT);
                // Require a non-empty stem before ".docx" so a bare dotfile like "-o .docx"
                // is not treated as a DOCX extension (matches defaultOutput's `dot > 0` rule).
                if (lower.length() > ".docx".length() && lower.endsWith(".docx")) {
                    return OutputFormat.DOCX;
                }
            }
        }
        return OutputFormat.PDF;
    }

    private static Path defaultOutput(boolean stdin, Path inputPath, OutputFormat outputFormat) {
        String ext = outputFormat.extension;
        if (stdin) {
            return Path.of("out" + ext);
        }
        String name = inputPath.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        Path parent = inputPath.toAbsolutePath().getParent();
        return parent != null ? parent.resolve(stem + ext) : Path.of(stem + ext);
    }

    private static MarkdownTheme resolveTheme(String name) {
        switch (name.toLowerCase(Locale.ROOT)) {
            case "light":
                return DefaultMarkdownTheme.light();
            case "dark":
                return DefaultMarkdownTheme.dark();
            case "github":
            case "github-light":
                return GitHubTheme.light();
            case "github-dark":
                return GitHubTheme.dark();
            case "academic":
                return AcademicTheme.light();
            case "minimal":
                return MinimalTheme.light();
            case "business":
            case "business-report":
                return BusinessReportTheme.light();
            default:
                return null;
        }
    }

    /**
     * Supplies {@code --version} from the Maven-filtered {@code gcmd-cli.properties} resource so
     * the reported version tracks the module {@code <version>} automatically. Replaces a hard-coded
     * string that silently drifted to a stale {@code 0.2.0-SNAPSHOT} at the v0.2.0 tag.
     */
    static final class ModuleVersionProvider implements CommandLine.IVersionProvider {
        @Override
        public String[] getVersion() throws IOException {
            Properties props = new Properties();
            try (var in = MarkdownCli.class.getResourceAsStream("/gcmd-cli.properties")) {
                if (in != null) {
                    props.load(in);
                }
            }
            return new String[] {"graph-compose-markdown CLI " + props.getProperty("version", "unknown")};
        }
    }

    /** Resolves {@code :shortcode:} to {@code <dir>/<shortcode>.png} on the filesystem. */
    private static EmojiResolver fileEmojiResolver(Path dir) {
        return shortcode -> {
            Path png = dir.resolve(shortcode + ".png");
            try {
                return Files.isRegularFile(png) ? Optional.of(Files.readAllBytes(png)) : Optional.empty();
            } catch (IOException e) {
                return Optional.empty();
            }
        };
    }

    /**
     * Builds the configured {@link CommandLine}. Package-private so tests can drive
     * {@code newCommandLine().execute(args)} through the same wiring {@link #main} uses.
     *
     * @return a command line with the clean-error execution handler installed
     */
    static CommandLine newCommandLine() {
        CommandLine cmd = new CommandLine(new MarkdownCli());
        // Turn any uncaught exception (an unwritable output directory, a missing bundled font,
        // …) into a clean `error: <message>` on stderr with a non-zero exit, instead of letting
        // picocli's default handler dump a raw Java stack trace at the user.
        cmd.setExecutionExceptionHandler((ex, commandLine, parseResult) -> {
            String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
            commandLine.getErr().println("error: " + message);
            return commandLine.getCommandSpec().exitCodeOnExecutionException();
        });
        return cmd;
    }

    public static void main(String[] args) {
        System.exit(newCommandLine().execute(args));
    }
}
