package io.github.demchaav.markdown.cli;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.InstanceOfAssertFactories.STRING;

/**
 * Drives the CLI in-process through {@link MarkdownCli#newCommandLine()} — the same wiring
 * {@code main} uses — and asserts the exit-code contract, PDF/DOCX format resolution,
 * stdout/stderr isolation, and clean error degradation.
 */
class MarkdownCliTest {

    @TempDir
    Path tmp;

    private record CliResult(int exitCode, byte[] outBytes, String err) {
        String outText() {
            return new String(outBytes, StandardCharsets.UTF_8);
        }
    }

    /** Runs the CLI, capturing both {@code System.out} and {@code System.err}. */
    private CliResult run(String... args) {
        return runWithStdin(null, args);
    }

    /** Runs the CLI with optional UTF-8 stdin content, capturing both {@code System.out} and {@code System.err}. */
    private CliResult runWithStdin(String stdinContent, String... args) {
        InputStream originalIn = System.in;
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        ByteArrayOutputStream outBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream errBuf = new ByteArrayOutputStream();
        if (stdinContent != null) {
            System.setIn(new ByteArrayInputStream(stdinContent.getBytes(StandardCharsets.UTF_8)));
        }
        System.setOut(new PrintStream(outBuf, true, StandardCharsets.UTF_8));
        System.setErr(new PrintStream(errBuf, true, StandardCharsets.UTF_8));
        try {
            int code = MarkdownCli.newCommandLine().execute(args);
            return new CliResult(code, outBuf.toByteArray(), errBuf.toString(StandardCharsets.UTF_8));
        } finally {
            System.setIn(originalIn);
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
    }

    private Path writeMarkdown(String name, String content) throws IOException {
        Path file = tmp.resolve(name);
        Files.writeString(file, content);
        return file;
    }

    private static void assertValidPdf(byte[] bytes) {
        assertThat(bytes.length).isGreaterThan(100);
        assertThat(new String(bytes, 0, 5, StandardCharsets.US_ASCII)).isEqualTo("%PDF-");
    }

    private static void assertValidDocxZip(byte[] bytes) throws IOException {
        assertThat(bytes.length).isGreaterThan(1000);
        assertThat(bytes[0]).isEqualTo((byte) 'P');
        assertThat(bytes[1]).isEqualTo((byte) 'K');
        List<String> entries = new ArrayList<>();
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                entries.add(entry.getName());
            }
        }
        assertThat(entries).contains("word/document.xml");
    }

    @Test
    void rendersMarkdownToPdf() throws IOException {
        Path input = writeMarkdown("in.md", "# Hello\n\nWorld with a [link](https://example.com).\n");
        Path output = tmp.resolve("out.pdf");

        CliResult result = run(input.toString(), "-o", output.toString());

        assertThat(result.exitCode()).isZero();
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).doesNotContain("[docx beta]");
        assertThat(Files.exists(output)).isTrue();
        assertValidPdf(Files.readAllBytes(output));
    }

    @Test
    void missingInputFileExitsWithCodeTwo() {
        CliResult result = run("definitely-does-not-exist.md");

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).contains("input file not found");
    }

    @Test
    void unknownThemeExitsWithCodeTwo() throws IOException {
        Path input = writeMarkdown("in.md", "# Title\n");

        CliResult result = run(input.toString(), "-t", "no-such-theme");

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).contains("unknown theme");
    }

    @Test
    void versionFlagPrintsTheModuleVersion() {
        CliResult result = run("--version");

        assertThat(result.exitCode()).isZero();
        String out = result.outText();
        assertThat(out).contains("graph-compose-markdown CLI");
        // A concrete version (filtered from the module <version>), never the literal placeholder.
        assertThat(out).containsPattern("CLI \\d+\\.\\d+");
        assertThat(out).doesNotContain("${project.version}");
    }

    @Test
    void nonUtf8InputFailsCleanlyWithCodeTwo() throws IOException {
        // A UTF-16/BOM (or ANSI) file: 0xFF 0xFE is not valid UTF-8, so the strict decoder
        // throws. The CLI must report a clean error, not leak a MalformedInputException trace.
        Path input = tmp.resolve("bad.md");
        Files.write(input, new byte[] {(byte) 0xFF, (byte) 0xFE, '#', ' ', 'x'});

        CliResult result = run(input.toString());

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).contains("as UTF-8");
        assertThat(result.err()).doesNotContain("\tat "); // no stack frame leaked
    }

    @Test
    void unwritableOutputDirectoryFailsCleanly() throws IOException {
        Path input = writeMarkdown("in.md", "# Title\n");
        // A regular file standing where a parent directory would need to be: createDirectories
        // throws, and the execution-exception handler must catch it cleanly (no stack trace).
        Path blocker = tmp.resolve("blocker");
        Files.writeString(blocker, "not a directory");
        Path output = blocker.resolve("sub").resolve("out.pdf");

        CliResult result = run(input.toString(), "-o", output.toString());

        assertThat(result.exitCode()).isNotZero();
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).startsWith("error:");
        assertThat(result.err()).doesNotContain("\tat "); // no stack frame leaked
    }

    @Test
    void dashOutputWritesThePdfToStdout() throws IOException {
        Path input = writeMarkdown("in.md", "# Hi\n\nWorld\n");

        CliResult result = run(input.toString(), "-o", "-");

        assertThat(result.exitCode()).isZero();
        assertValidPdf(result.outBytes());
        assertThat(result.err()).contains("-> <stdout>").doesNotContain("[docx beta]");
    }

    @Test
    void rendersMarkdownToDocxWhenOutputEndsWithDocx() throws IOException {
        Path input = writeMarkdown("in.md", "# Hello DOCX\n\nBody text with **bold**.\n");
        Path output = tmp.resolve("out.docx");

        CliResult result = run(input.toString(), "-o", output.toString());

        assertThat(result.exitCode()).isZero();
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).contains("[docx beta]").doesNotContain("Log4j API could not find");
        assertThat(Files.exists(output)).isTrue();
        assertValidDocxZip(Files.readAllBytes(output));
    }

    @Test
    void explicitDocxFormatUsesDocxDefaultExtension() throws IOException {
        Path input = writeMarkdown("notes.md", "# Notes\n\nParagraph.\n");

        CliResult result = run(input.toString(), "-f", "docx");

        Path expected = tmp.resolve("notes.docx");
        assertThat(result.exitCode()).isZero();
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).contains("[docx beta]").doesNotContain("Log4j API could not find");
        assertThat(Files.exists(expected)).isTrue();
        assertValidDocxZip(Files.readAllBytes(expected));
    }

    @Test
    void explicitFormatOverridesOutputExtensionPrecedence() throws IOException {
        Path input = writeMarkdown("in.md", "# Precedence\n\nBody.\n");

        // Explicit -f pdf wins over .docx output extension.
        Path pdfWithDocxName = tmp.resolve("forced-pdf.docx");
        CliResult pdfRes = run(input.toString(), "-f", "pdf", "-o", pdfWithDocxName.toString());
        assertThat(pdfRes.exitCode()).isZero();
        assertThat(pdfRes.err()).doesNotContain("[docx beta]");
        assertValidPdf(Files.readAllBytes(pdfWithDocxName));

        // Explicit -f docx wins over .pdf output extension.
        Path docxWithPdfName = tmp.resolve("forced-docx.pdf");
        CliResult docxRes = run(input.toString(), "-f", "docx", "-o", docxWithPdfName.toString());
        assertThat(docxRes.exitCode()).isZero();
        assertThat(docxRes.err()).contains("[docx beta]");
        assertValidDocxZip(Files.readAllBytes(docxWithPdfName));
    }

    @Test
    void formatAndExtensionMatchingAreCaseInsensitiveAndIgnoreBareDotfile() throws IOException {
        Path input = writeMarkdown("case.md", "# Case\n\nBody.\n");

        Path upperExt = tmp.resolve("OUT.DOCX");
        CliResult upperExtRes = run(input.toString(), "-o", upperExt.toString());
        assertThat(upperExtRes.exitCode()).isZero();
        assertThat(upperExtRes.err()).contains("[docx beta]");
        assertValidDocxZip(Files.readAllBytes(upperExt));

        Path upperFlagOut = tmp.resolve("long-flag.docx");
        CliResult upperFlagRes = run(input.toString(), "--format", "DOCX", "-o", upperFlagOut.toString());
        assertThat(upperFlagRes.exitCode()).isZero();
        assertValidDocxZip(Files.readAllBytes(upperFlagOut));

        // A bare dotfile ".docx" has no stem and must not be inferred as DOCX.
        Path dotfile = tmp.resolve(".docx");
        CliResult dotRes = run(input.toString(), "-o", dotfile.toString());
        assertThat(dotRes.exitCode()).isZero();
        assertThat(dotRes.err()).doesNotContain("[docx beta]");
        assertValidPdf(Files.readAllBytes(dotfile));
    }

    @Test
    void dashOutputWithDocxFormatWritesDocxToStdout() throws IOException {
        Path input = writeMarkdown("in.md", "# Pipe DOCX\n\nStreamed.\n");

        CliResult result = run(input.toString(), "-f", "docx", "-o", "-");

        assertThat(result.exitCode()).isZero();
        assertThat(result.err()).contains("-> <stdout> [docx beta]").doesNotContain("Log4j API could not find");
        assertValidDocxZip(result.outBytes());
    }

    @Test
    void stdinWithDocxFormatRendersToFileAndStdout() throws IOException {
        Path outFile = tmp.resolve("stdin-out.docx");
        CliResult fileRes = runWithStdin("# From stdin\n\nHello **DOCX**.\n", "-", "-f", "docx", "-o", outFile.toString());
        assertThat(fileRes.exitCode()).isZero();
        assertThat(fileRes.outBytes()).isEmpty();
        assertThat(fileRes.err()).contains("<stdin>").contains("[docx beta]");
        assertValidDocxZip(Files.readAllBytes(outFile));

        CliResult pipeRes = runWithStdin("# Pipe stdin\n\nStreamed.\n", "-", "-f", "docx", "-o", "-");
        assertThat(pipeRes.exitCode()).isZero();
        assertThat(pipeRes.err()).contains("<stdin> -> <stdout> [docx beta]");
        assertValidDocxZip(pipeRes.outBytes());
    }

    @Test
    void monoJetbrainsAndStrictErrorHandlingWorkWithDocx() throws IOException {
        Path codeMd = writeMarkdown("code.md", "# Code\n\n```java\nint x = 1;\n```\n");
        Path codeOut = tmp.resolve("code.docx");
        CliResult jbRes = run(codeMd.toString(), "--mono-jetbrains", "-o", codeOut.toString());
        assertThat(jbRes.exitCode()).isZero();
        assertValidDocxZip(Files.readAllBytes(codeOut));

        Path rawHtml = writeMarkdown("raw.md", "<div>raw html</div>\n");
        Path strictOut = tmp.resolve("strict.docx");
        CliResult strictRes = run(rawHtml.toString(), "--strict", "-o", strictOut.toString());
        assertThat(strictRes.exitCode()).isEqualTo(1);
        assertThat(strictRes.outBytes()).isEmpty();
        assertThat(strictOut).doesNotExist();
        assertThat(strictRes.err().lines().toList()).containsExactly(
                "error: strict mode: 1 problem",
                "  line 1: unsupported block HTML kept as text: \"<div>raw html</div>\"");
    }

    /** Raw HTML, a formula and a Mermaid diagram, then Japanese, which no font of the PDF has. */
    private static final String UNSUPPORTED_AND_LOST = """
            # Mixed

            Tag <u>under</u> and $E = mc^2$.

            ```mermaid
            flowchart TD
            ```

            日本語
            """;

    @Test
    void unsupportedContentIsWarnedWithItsLineBeforeTheLostCharacters() throws IOException {
        Path input = writeMarkdown("mixed.md", UNSUPPORTED_AND_LOST);
        Path out = tmp.resolve("mixed.pdf");

        CliResult result = run(input.toString(), "-o", out.toString());

        assertThat(result.exitCode()).isZero();
        assertValidPdf(Files.readAllBytes(out));
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err().lines().filter(l -> l.startsWith("warning: ")).toList()).containsExactly(
                "warning: line 3: unsupported inline HTML kept as text: \"<u>\"",
                "warning: line 3: unsupported inline HTML kept as text: \"</u>\"",
                "warning: line 3: unsupported formula kept as text: \"$E = mc^2$\"",
                "warning: line 5: unsupported Mermaid diagram kept as text: \"flowchart TD\"",
                "warning: font Helvetica has no glyph for U+65E5 '日': the PDF draws '?' (1 time) near \"日本語\"",
                "warning: font Helvetica has no glyph for U+672C '本': the PDF draws '?' (1 time) near \"日本語\"",
                "warning: font Helvetica has no glyph for U+8A9E '語': the PDF draws '?' (1 time) near \"日本語\"");
    }

    @Test
    void anUncitedFootnoteIsWarnedWithItsLineAndRefusedInStrictMode() throws IOException {
        Path input = writeMarkdown("uncited.md", "Body [^x].\n\n[^x]: Shown.\n\n[^old]: Never cited.\n");
        Path out = tmp.resolve("uncited.pdf");

        CliResult result = run(input.toString(), "-o", out.toString());

        assertThat(result.exitCode()).isZero();
        assertValidPdf(Files.readAllBytes(out));
        assertThat(result.err().lines().filter(l -> l.startsWith("warning: ")).toList()).containsExactly(
                "warning: line 5: footnote definition not used, not shown: \"[^old]: Never cited.\"");

        Path strictOut = tmp.resolve("uncited-strict.pdf");
        CliResult strict = run(input.toString(), "--strict", "-o", strictOut.toString());
        assertThat(strict.exitCode()).isEqualTo(1);
        assertThat(strictOut).doesNotExist();
        assertThat(strict.err().lines().toList()).containsExactly(
                "error: strict mode: 1 problem",
                "  line 5: footnote definition not used, not shown: \"[^old]: Never cited.\"");
    }

    @Test
    void docxWarnsAboutUnsupportedContentButNotAboutGlyphsItKeeps() throws IOException {
        Path input = writeMarkdown("mixed-docx.md", UNSUPPORTED_AND_LOST);
        Path out = tmp.resolve("mixed.docx");

        CliResult result = run(input.toString(), "-o", out.toString());

        assertThat(result.exitCode()).isZero();
        assertValidDocxZip(Files.readAllBytes(out));
        assertThat(result.err().lines().filter(l -> l.startsWith("warning: ")).toList()).hasSize(4)
                .allMatch(l -> l.contains("unsupported"));
    }

    @Test
    void strictModeListsEveryUnsupportedPlaceAtOnceForPdfAndDocx() throws IOException {
        Path input = writeMarkdown("mixed-strict.md", UNSUPPORTED_AND_LOST);
        List<String> expected = List.of(
                "error: strict mode: 4 problems",
                "  line 3: unsupported inline HTML kept as text: \"<u>\"",
                "  line 3: unsupported inline HTML kept as text: \"</u>\"",
                "  line 3: unsupported formula kept as text: \"$E = mc^2$\"",
                "  line 5: unsupported Mermaid diagram kept as text: \"flowchart TD\"");

        for (String name : List.of("mixed-strict.pdf", "mixed-strict.docx")) {
            Path out = tmp.resolve(name);
            CliResult result = run(input.toString(), "--strict", "-o", out.toString());
            assertThat(result.exitCode()).isEqualTo(1);
            assertThat(out).doesNotExist();
            assertThat(result.outBytes()).isEmpty();
            assertThat(result.err().lines().toList()).isEqualTo(expected);
        }
        CliResult piped = run(input.toString(), "--strict", "-f", "docx", "-o", "-");
        assertThat(piped.exitCode()).isEqualTo(1);
        assertThat(piped.outBytes()).isEmpty();
        assertThat(piped.err().lines().toList()).isEqualTo(expected);
    }

    @Test
    void strictModeStopsTheListAtTwentyPlaces() throws IOException {
        Path input = writeMarkdown("many-tags.md", "<i>x</i> ".repeat(12) + "\n");

        CliResult result = run(input.toString(), "--strict", "-o", tmp.resolve("many-tags.pdf").toString());

        assertThat(result.exitCode()).isEqualTo(1);
        List<String> lines = result.err().lines().toList();
        assertThat(lines).hasSize(22);
        assertThat(lines.get(0)).isEqualTo("error: strict mode: 24 problems");
        assertThat(lines.get(1)).isEqualTo("  line 1: unsupported inline HTML kept as text: \"<i>\"");
        assertThat(lines.get(21)).isEqualTo("  … and 4 more");
    }

    @Test
    void lostCharactersAreWarnedOnStderrAndTheOutputIsStillWritten() throws IOException {
        // the CLI runs with slf4j-nop: the warnings do not come from the engine's log
        Path input = writeMarkdown("lost.md", "日本語 []\n");
        Path out = tmp.resolve("lost.pdf");

        CliResult result = run(input.toString(), "-o", out.toString());

        assertThat(result.exitCode()).isZero();
        assertThat(result.outBytes()).isEmpty();
        assertValidPdf(Files.readAllBytes(out));
        assertThat(result.err().lines()).hasSize(5);
        assertThat(result.err()).contains(
                "warning: font Helvetica has no glyph for U+65E5 '日': the PDF draws '?' (1 time) near \"日本語 [<U+E000>]\"",
                "warning: U+E000 is removed from the output (1 time) near \"日本語 [<U+E000>]\"");
    }

    /**
     * The CLI ships graph-compose-fonts 1.0.0: its PDF draws Cyrillic and symbols the built-in
     * fonts lack in Fira Sans, while Arabic, in Amiri only from 1.1.0, is still drawn as '?' and
     * warned about.
     */
    @Test
    void thePdfDrawsCyrillicAndSymbolsInTheBundledFontsAndWarnsAboutArabic() throws IOException {
        Path input = writeMarkdown("scripts.md", "Жук ≤ ≥ → ₴ عربي\n");
        Path out = tmp.resolve("scripts.pdf");

        CliResult result = run(input.toString(), "-o", out.toString());

        assertThat(result.exitCode()).isZero();
        assertThat(result.err().lines().filter(l -> l.startsWith("warning: ")).toList()).containsExactly(
                "warning: font Helvetica has no glyph for U+0639 'ع': the PDF draws '?' (1 time) near \"Жук ≤ ≥ → ₴ عربي\"",
                "warning: font Helvetica has no glyph for U+0631 'ر': the PDF draws '?' (1 time) near \"Жук ≤ ≥ → ₴ عربي\"",
                "warning: font Helvetica has no glyph for U+0628 'ب': the PDF draws '?' (1 time) near \"Жук ≤ ≥ → ₴ عربي\"",
                "warning: font Helvetica has no glyph for U+064A 'ي': the PDF draws '?' (1 time) near \"Жук ≤ ≥ → ₴ عربي\"");
        try (PDDocument pdf = Loader.loadPDF(Files.readAllBytes(out))) {
            assertThat(new PDFTextStripper().getText(pdf)).contains("Жук ≤ ≥ → ₴");
        }
    }

    @Test
    void warningsRepeatInOneJvmWithTheSlf4jNopBinding() throws Exception {
        // The CLI ships slf4j-nop, and the engine logs a missing glyph only once per JVM:
        // the second run must warn exactly like the first.
        assertThat(Class.forName("org.slf4j.nop.NOPServiceProvider")).isNotNull();
        Path input = writeMarkdown("again.md", "日本語\n");

        for (int i = 0; i < 2; i++) {
            CliResult result = run(input.toString(), "-o", tmp.resolve("again" + i + ".pdf").toString());
            assertThat(result.exitCode()).isZero();
            assertThat(result.err()).contains(
                    "warning: font Helvetica has no glyph for U+65E5 '日': the PDF draws '?' (1 time) near \"日本語\"");
        }
    }

    @Test
    void warningsStopAtTwentyLinesAndCountTheRest() throws IOException {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < 25; i++) {
            text.appendCodePoint(0x3041 + i); // hiragana, which no font of the PDF has
        }
        Path input = writeMarkdown("many.md", text + "\n");

        CliResult result = run(input.toString(), "-o", tmp.resolve("many.pdf").toString());

        assertThat(result.exitCode()).isZero();
        List<String> warnings = result.err().lines().filter(l -> l.startsWith("warning: ")).toList();
        assertThat(warnings).hasSize(21);
        assertThat(warnings.get(20)).isEqualTo("warning: … and 5 more");
    }

    @Test
    void stdoutCarriesOnlyTheDocumentWhileWarningsGoToStderr() throws IOException {
        Path input = writeMarkdown("pipe.md", "日本語\n");

        CliResult result = run(input.toString(), "-o", "-");

        assertThat(result.exitCode()).isZero();
        assertValidPdf(result.outBytes());
        assertThat(result.err()).contains("warning: font Helvetica has no glyph for U+65E5 '日'");
    }

    @Test
    void docxGetsNoMissingGlyphWarningsButStillGetsRemovedCharacterWarnings() throws IOException {
        Path input = writeMarkdown("docx.md", "日本語 []\n");
        Path out = tmp.resolve("docx.docx");

        CliResult result = run(input.toString(), "-o", out.toString());

        assertThat(result.exitCode()).isZero();
        assertValidDocxZip(Files.readAllBytes(out));
        assertThat(result.err()).doesNotContain("no glyph")
                .contains("warning: U+E000 is removed from the output (1 time)");
    }

    @Test
    void strictModeListsTheProblemsWritesNoFileAndExitsOne() throws IOException {
        Path input = writeMarkdown("strict.md", "日本語\n");
        Path out = tmp.resolve("strict.pdf");

        CliResult result = run(input.toString(), "--strict", "-o", out.toString());

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(out).doesNotExist();
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err().lines().toList()).containsExactly(
                "error: strict mode: 3 problems",
                "  font Helvetica has no glyph for U+65E5 '日': the PDF draws '?' (1 time) near \"日本語\"",
                "  font Helvetica has no glyph for U+672C '本': the PDF draws '?' (1 time) near \"日本語\"",
                "  font Helvetica has no glyph for U+8A9E '語': the PDF draws '?' (1 time) near \"日本語\"");
    }

    @Test
    void strictModeToStdoutWritesNothingOnStdout() throws IOException {
        Path input = writeMarkdown("strict-pipe.md", "日本語\n");

        CliResult result = run(input.toString(), "--strict", "-o", "-");

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).startsWith("error: strict mode: 3 problems");
    }

    @Test
    void strictDocxAcceptsCharactersThePdfFontLacksButRefusesRemovedOnes() throws IOException {
        Path kept = writeMarkdown("kept.md", "日本語\n");
        Path keptOut = tmp.resolve("kept.docx");
        CliResult keptRes = run(kept.toString(), "--strict", "-o", keptOut.toString());
        assertThat(keptRes.exitCode()).isZero();
        assertValidDocxZip(Files.readAllBytes(keptOut));
        assertThat(keptRes.err()).doesNotContain("warning");

        Path removed = writeMarkdown("removed.md", "日本語 []\n");
        Path removedOut = tmp.resolve("removed.docx");
        CliResult removedRes = run(removed.toString(), "--strict", "-o", removedOut.toString());
        assertThat(removedRes.exitCode()).isEqualTo(1);
        assertThat(removedOut).doesNotExist();
        assertThat(removedRes.err().lines().toList()).containsExactly(
                "error: strict mode: 1 problem",
                "  U+E000 is removed from the output (1 time) near \"日本語 [<U+E000>]\"");
    }

    @Test
    void cleanInputPrintsNoWarnings() throws IOException {
        Path input = writeMarkdown("clean.md", "Is it fine? Yes — “quite”.\n");

        CliResult result = run(input.toString(), "--strict", "-o", tmp.resolve("clean.pdf").toString());

        assertThat(result.exitCode()).isZero();
        assertThat(result.err().lines()).hasSize(1).allMatch(l -> l.startsWith("Rendered "));
    }

    @Test
    void strictHelpNamesEveryRefusalCase() {
        CommandLine cmd = MarkdownCli.newCommandLine();
        cmd.getCommandSpec().usageMessage().width(500); // one line per option: no wrapping to undo
        String help = cmd.getUsageMessage(CommandLine.Help.Ansi.OFF).replaceAll("\\s+", " ");

        assertThat(help).contains("--strict Fail on unsupported Markdown, unavailable images, characters "
                + "the output would lose, content a PDF page would cut off at its bottom edge, or a DOCX "
                + "that would be written without page layout, instead of degrading gracefully; no output "
                + "is written.");
    }

    @Test
    void emojiHelpSaysWhatHappensToAFileThatIsNotAPicture() {
        CommandLine cmd = MarkdownCli.newCommandLine();
        cmd.getCommandSpec().usageMessage().width(500); // one line per option: no wrapping to undo
        String help = cmd.getUsageMessage(CommandLine.Help.Ansi.OFF).replaceAll("\\s+", " ");

        assertThat(help).contains("-e, --emoji=DIR Directory of emoji PNGs named <shortcode>.png; enables "
                + ":shortcode: inline images. A file that is empty or not a picture is shown as if it were "
                + "missing, reported as an unavailable image, and refused by --strict.");
    }

    /**
     * Each way strict mode refuses a document, written under {@code keep/<case>/deep/}: {@code keep}
     * exists beforehand, the two levels below it do not. Unsupported Markdown and unavailable
     * images are refused by {@code render}; lost characters only as the output is written.
     */
    @Test
    void strictRefusalLeavesNoFileAndNoDirectoryBehind() throws IOException {
        Path keep = Files.createDirectories(tmp.resolve("keep"));
        record Case(String name, String markdown, String extension, List<String> err) {}
        List<Case> cases = List.of(
                new Case("html", "<div>raw html</div>\n", "pdf", List.of(
                        "error: strict mode: 1 problem",
                        "  line 1: unsupported block HTML kept as text: \"<div>raw html</div>\"")),
                new Case("html-docx", "<div>raw html</div>\n", "docx", List.of(
                        "error: strict mode: 1 problem",
                        "  line 1: unsupported block HTML kept as text: \"<div>raw html</div>\"")),
                new Case("image", "# T\n\n![a](missing.png)\n", "pdf", List.of(
                        "error: strict mode: 1 problem",
                        "  line 3: image not shown: missing.png (alt text kept)")),
                new Case("image-docx", "# T\n\n![a](missing.png)\n", "docx", List.of(
                        "error: strict mode: 1 problem",
                        "  line 3: image not shown: missing.png (alt text kept)")),
                new Case("glyph", "日本語\n", "pdf", List.of(
                        "error: strict mode: 3 problems",
                        "  font Helvetica has no glyph for U+65E5 '日': the PDF draws '?' (1 time) near \"日本語\"",
                        "  font Helvetica has no glyph for U+672C '本': the PDF draws '?' (1 time) near \"日本語\"",
                        "  font Helvetica has no glyph for U+8A9E '語': the PDF draws '?' (1 time) near \"日本語\"")),
                new Case("removed-docx", "日本語 \uE000\n", "docx", List.of(
                        "error: strict mode: 1 problem",
                        "  U+E000 is removed from the output (1 time) near \"日本語 <U+E000>\"")));

        for (Case c : cases) {
            Path input = writeMarkdown(c.name() + ".md", c.markdown());
            Path out = keep.resolve(c.name()).resolve("deep").resolve("out." + c.extension());

            CliResult result = run(input.toString(), "--strict", "-o", out.toString());

            assertThat(result.exitCode()).as(c.name()).isEqualTo(1);
            assertThat(result.outBytes()).as(c.name()).isEmpty();
            assertThat(result.err().lines().toList()).as(c.name()).isEqualTo(c.err());
            assertThat(keep.resolve(c.name())).as(c.name()).doesNotExist();
        }
        assertThat(keep).isEmptyDirectory();
    }

    @Test
    void nonStrictRunCreatesTheMissingOutputDirectories() throws IOException {
        Path input = writeMarkdown("deep.md", "# Deep\n\n日本語\n");
        for (String extension : List.of("pdf", "docx")) {
            Path out = tmp.resolve("new-" + extension).resolve("a").resolve("b").resolve("out." + extension);

            CliResult result = run(input.toString(), "-o", out.toString());

            assertThat(result.exitCode()).isZero();
            assertThat(out).isRegularFile();
        }
        assertValidPdf(Files.readAllBytes(tmp.resolve("new-pdf/a/b/out.pdf")));
        assertValidDocxZip(Files.readAllBytes(tmp.resolve("new-docx/a/b/out.docx")));
    }

    /**
     * A file name too long for the file system makes the write fail after the output's missing
     * directories were made; they are removed again.
     */
    @Test
    void failedWriteLeavesNoDirectoryBehind() throws IOException {
        Path input = writeMarkdown("long.md", "# Long\n");
        for (String extension : List.of("pdf", "docx")) {
            Path top = tmp.resolve("failed-" + extension);
            // NTFS, ext4 and APFS all refuse a file name longer than 255 characters.
            Path out = top.resolve("a").resolve("x".repeat(300) + "." + extension);

            CliResult result = run(input.toString(), "-o", out.toString());

            assertThat(result.exitCode()).isEqualTo(1);
            assertThat(result.outBytes()).isEmpty();
            assertThat(result.err().lines().toList()).singleElement(as(STRING))
                    .startsWith("error: failed to render: ");
            assertThat(top).doesNotExist();
        }
    }

    /** An emoji directory holding a damaged and an empty file for two of the shortcodes used. */
    private Path badEmojiDirectory() throws IOException {
        Path emoji = Files.createDirectories(tmp.resolve("emoji"));
        Files.writeString(emoji.resolve("smile.png"), "not an image");
        Files.write(emoji.resolve("wave.png"), new byte[0]);
        return emoji;
    }

    /** The text of a DOCX file's body, read from its {@code <w:t>} runs. */
    private static String docxText(byte[] docx) throws IOException {
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zis.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    String xml = new String(zis.readAllBytes(), StandardCharsets.UTF_8);
                    return xml.replaceAll("<w:p[ >]", "\n$0").replaceAll("<[^>]+>", "");
                }
            }
        }
        throw new AssertionError("no word/document.xml");
    }

    @Test
    void anEmojiFileThatIsNotAPictureIsWarnedAndShownAsItsShortcode() throws IOException {
        Path emoji = badEmojiDirectory();
        Path input = writeMarkdown("emoji.md", "# Hi :smile:\n\nWave :wave: and :tada: here.\n");
        for (String extension : List.of("pdf", "docx")) {
            Path out = tmp.resolve("emoji." + extension);

            CliResult result = run(input.toString(), "-e", emoji.toString(), "-o", out.toString());

            assertThat(result.exitCode()).as(extension).isZero();
            assertThat(result.outBytes()).as(extension).isEmpty();
            assertThat(result.err().lines().skip(1).toList()).as(extension).containsExactly(
                    "warning: line 1: emoji image not shown: smile (shown as the emoji or as :smile: text)",
                    "warning: line 3: emoji image not shown: wave (shown as the emoji or as :wave: text)");
            assertThat(out).isRegularFile();
        }
        assertValidPdf(Files.readAllBytes(tmp.resolve("emoji.pdf")));
        assertThat(docxText(Files.readAllBytes(tmp.resolve("emoji.docx"))))
                .contains("Hi :smile:", "Wave :wave: and :tada: here.");
    }

    @Test
    void strictModeRefusesAnEmojiFileThatIsNotAPictureAndLeavesNothingBehind() throws IOException {
        Path emoji = badEmojiDirectory();
        Path input = writeMarkdown("emoji-strict.md", "Hi :smile: and :wave:\n");
        for (String extension : List.of("pdf", "docx")) {
            Path top = tmp.resolve("strict-" + extension);
            Path out = top.resolve("deep").resolve("out." + extension);

            CliResult result = run(input.toString(), "--strict", "-e", emoji.toString(), "-o", out.toString());

            assertThat(result.exitCode()).as(extension).isEqualTo(1);
            assertThat(result.outBytes()).as(extension).isEmpty();
            assertThat(result.err().lines().toList()).as(extension).containsExactly(
                    "error: strict mode: 2 problems",
                    "  line 1: emoji image not shown: smile (shown as the emoji or as :smile: text)",
                    "  line 1: emoji image not shown: wave (shown as the emoji or as :wave: text)");
            assertThat(top).as(extension).doesNotExist();
        }
        CliResult piped = run(input.toString(), "--strict", "-e", emoji.toString(), "-o", "-");
        assertThat(piped.exitCode()).isEqualTo(1);
        assertThat(piped.outBytes()).isEmpty();
    }

    /**
     * A table whose header row, which repeats on every page the table continues on, is taller
     * than a page: the engine cannot lay it out.
     */
    private static String tallHeaderMarkdown() {
        return "# Rows\n\n| ID | " + "layout ".repeat(3000).strip() + " |\n|---|---|\n| row | short |\n";
    }

    /** A table whose one body row is taller than a page: the engine gives it a page of its own. */
    private static String tallBodyRowMarkdown() {
        return "# Rows\n\n| ID | Description |\n|---|---|\n| row | " + "layout ".repeat(3000).strip()
                + " |\n";
    }

    /** How the CLI names the cut of {@link #tallBodyRowMarkdown()}: its first cell, centred, is cut first. */
    private static final String TALL_ROW_CUT = "line 5: content cut at the bottom edge of page 2 in the PDF and"
            + " page images, from the paragraph starting \"row\"";

    /**
     * The PDF cuts the end of a body row taller than a page: a warning, or a refusal in strict
     * mode. The DOCX keeps the whole row, so it is written without either.
     */
    @Test
    void aBodyRowTallerThanAPageIsWarnedForThePdfAndRefusedInStrictMode() throws IOException {
        Path input = writeMarkdown("tall-row.md", tallBodyRowMarkdown());
        Path docx = tmp.resolve("tall-row.docx");
        Path pdf = tmp.resolve("tall-row.pdf");
        Path strictPdf = tmp.resolve("tall-row-strict.pdf");

        CliResult lenientPdf = run(input.toString(), "-o", pdf.toString());
        assertThat(lenientPdf.exitCode()).isZero();
        assertThat(pdf).isNotEmptyFile();
        assertThat(lenientPdf.err().lines().toList()).hasSize(2).last(as(STRING))
                .isEqualTo("warning: " + TALL_ROW_CUT);

        CliResult strict = run(input.toString(), "--strict", "-o", strictPdf.toString());
        assertThat(strict.exitCode()).isEqualTo(1);
        assertThat(strict.outBytes()).isEmpty();
        assertThat(strictPdf).doesNotExist();
        assertThat(strict.err().lines().toList())
                .containsExactly("error: strict mode: 1 problem", "  " + TALL_ROW_CUT);

        CliResult strictDocx = run(input.toString(), "--strict", "-o", docx.toString());
        assertThat(strictDocx.exitCode()).isZero();
        assertThat(strictDocx.outBytes()).isEmpty();
        assertValidDocxZip(Files.readAllBytes(docx));
        assertThat(strictDocx.err().lines().toList()).as("no warning: the DOCX keeps the row")
                .singleElement(as(STRING)).startsWith("Rendered ");

        CliResult piped = run(input.toString(), "-o", "-");
        assertThat(piped.exitCode()).isZero();
        assertValidPdf(piped.outBytes());
        assertThat(piped.err().lines().toList()).hasSize(2).last(as(STRING)).isEqualTo("warning: " + TALL_ROW_CUT);
    }

    private static final String NO_LAYOUT_TAIL =
            "; Word breaks the pages itself, so a heading can end a page and a table row can split";

    @Test
    void aDocxWrittenWithoutPageLayoutIsWarnedAndStillWritten() throws IOException {
        Path input = writeMarkdown("tall.md", tallHeaderMarkdown());
        Path out = tmp.resolve("tall.docx");

        CliResult result = run(input.toString(), "-o", out.toString());

        assertThat(result.exitCode()).isZero();
        assertValidDocxZip(Files.readAllBytes(out));
        List<String> lines = result.err().lines().toList();
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).startsWith("Rendered ");
        assertThat(lines.get(1)).startsWith("warning: DOCX written without page layout: Node '")
                .endsWith("..." + NO_LAYOUT_TAIL);

        CliResult piped = run(input.toString(), "-f", "docx", "-o", "-");
        assertThat(piped.exitCode()).isZero();
        assertValidDocxZip(piped.outBytes());
        assertThat(piped.err().lines().toList()).hasSize(2).last(as(STRING))
                .startsWith("warning: DOCX written without page layout: ");
    }

    @Test
    void strictModeRefusesADocxWithoutPageLayoutAndLeavesNothingBehind() throws IOException {
        Path input = writeMarkdown("tall-strict.md", tallHeaderMarkdown());
        Path top = tmp.resolve("strict-tall");
        Path out = top.resolve("deep").resolve("out.docx");

        CliResult result = run(input.toString(), "--strict", "-o", out.toString());

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(result.outBytes()).isEmpty();
        List<String> lines = result.err().lines().toList();
        assertThat(lines).hasSize(2);
        assertThat(lines.get(0)).isEqualTo("error: strict mode: 1 problem");
        assertThat(lines.get(1)).startsWith("  DOCX written without page layout: Node '").endsWith(NO_LAYOUT_TAIL);
        assertThat(top).doesNotExist();

        CliResult piped = run(input.toString(), "--strict", "-f", "docx", "-o", "-");
        assertThat(piped.exitCode()).isEqualTo(1);
        assertThat(piped.outBytes()).isEmpty();
        assertThat(piped.err()).startsWith("error: strict mode: 1 problem");
    }

    @Test
    void aPdfOfADocumentThatCannotBeLaidOutFailsWithoutTheDocxWarning() throws IOException {
        Path input = writeMarkdown("tall-pdf.md", tallHeaderMarkdown());
        Path out = tmp.resolve("tall.pdf");

        CliResult result = run(input.toString(), "-o", out.toString());

        assertThat(result.exitCode()).isEqualTo(1);
        assertThat(out).doesNotExist();
        assertThat(result.err()).startsWith("error: failed to render: ").doesNotContain("DOCX written");
    }

    @Test
    void unknownFormatExitsWithCodeTwo() throws IOException {
        Path input = writeMarkdown("in.md", "# Title\n");

        CliResult result = run(input.toString(), "-f", "html");

        assertThat(result.exitCode()).isEqualTo(2);
        assertThat(result.outBytes()).isEmpty();
        assertThat(result.err()).contains("unknown format");
    }
}
