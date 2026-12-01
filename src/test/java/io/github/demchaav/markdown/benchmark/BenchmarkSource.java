package io.github.demchaav.markdown.benchmark;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The benchmark and the parts cut from it in memory: part 0 is the text before section 1,
 * parts 1 to 10 are the sections. Nothing is added, dropped or changed.
 */
final class BenchmarkSource {

    static final int PARTS = 11;

    private static final Pattern FENCE = Pattern.compile("^ *(`{3,})(.*)$");
    private static final Pattern HEADING = Pattern.compile("^(#{1,6}) (.+)$");

    private final String whole;
    private final List<String> parts;

    private BenchmarkSource(String whole) {
        this.whole = whole;
        this.parts = cut(whole);
    }

    /** A heading of the source. */
    record Heading(int level, String text) {
    }

    /** A fenced code block: its language and its lines, without the indent of the fence. */
    record Code(String language, List<String> lines) {
        String text() {
            return String.join("\n", lines);
        }
    }

    static BenchmarkSource load() {
        return verified(resource("rendering-benchmark.md"));
    }

    /** Accepts only the pinned bytes. */
    static BenchmarkSource verified(byte[] bytes) {
        String actual;
        try {
            actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
        if (!actual.equals(BenchmarkSourceIntegrityTest.SHA_256)) {
            throw new IllegalArgumentException("the benchmark is not the accepted source, its SHA-256 is " + actual);
        }
        return new BenchmarkSource(new String(bytes, StandardCharsets.UTF_8));
    }

    static byte[] resource(String name) {
        try (InputStream in = BenchmarkSource.class.getResourceAsStream("/markdown/benchmark/" + name)) {
            if (in == null) {
                throw new IllegalStateException("missing test resource " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    String whole() {
        return whole;
    }

    List<String> parts() {
        return parts;
    }

    /** Cuts before every level-two heading that is not inside a code fence. */
    static List<String> cut(String markdown) {
        List<String> out = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        Fences fences = new Fences();
        for (String line : markdown.split("(?<=\n)")) {
            if (!fences.isCode(line) && line.startsWith("## ")) {
                out.add(current.toString());
                current.setLength(0);
            }
            current.append(line);
        }
        out.add(current.toString());
        return List.copyOf(out);
    }

    static List<Heading> headings(String markdown) {
        List<Heading> out = new ArrayList<>();
        Fences fences = new Fences();
        for (String line : markdown.split("\n")) {
            Matcher m = HEADING.matcher(line);
            if (!fences.isCode(line) && m.matches()) {
                out.add(new Heading(m.group(1).length(), m.group(2)));
            }
        }
        return out;
    }

    static List<Code> codeBlocks(String markdown) {
        List<Code> out = new ArrayList<>();
        Fences fences = new Fences();
        List<String> lines = new ArrayList<>();
        String language = "";
        int indent = 0;
        for (String line : markdown.split("\n")) {
            boolean before = fences.open > 0;
            fences.isCode(line);
            boolean after = fences.open > 0;
            if (!before && after) {
                lines = new ArrayList<>();
                language = line.strip().replace("`", "");
                indent = line.indexOf('`');
            } else if (before && !after) {
                out.add(new Code(language, List.copyOf(lines)));
            } else if (before) {
                lines.add(line.substring(Math.min(indent, line.length())));
            }
        }
        return out;
    }

    /** The lines of {@code expected-text.txt} for one part, or for every part if it is negative. */
    static List<String> expectedText(int part) {
        List<String> out = new ArrayList<>();
        int current = -1;
        for (String line : new String(resource("expected-text.txt"), StandardCharsets.UTF_8).lines().toList()) {
            if (line.startsWith("== ")) {
                current = Integer.parseInt(line.substring(3).strip());
            } else if (!line.isBlank() && (part < 0 || part == current)) {
                out.add(line);
            }
        }
        return out;
    }

    /** The text without white space, so that line wrapping does not matter. */
    static String compact(String text) {
        StringBuilder out = new StringBuilder();
        text.codePoints().filter(c -> !isBlank(c)).forEach(out::appendCodePoint);
        return out.toString();
    }

    static boolean isBlank(int codePoint) {
        return Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint);
    }

    /** The expected lines that {@code actual} does not contain in this order. */
    static List<String> missing(List<String> expected, String actual) {
        String text = compact(actual);
        List<String> out = new ArrayList<>();
        int from = 0;
        for (String line : expected) {
            String wanted = compact(line);
            int at = text.indexOf(wanted, from);
            if (at < 0) {
                out.add(line);
            } else {
                from = at + wanted.length();
            }
        }
        return out;
    }

    /** Follows backtick fences line by line, opened and closed as in CommonMark. */
    private static final class Fences {
        private int open;

        /** Whether {@code line} is a fence or is inside one. */
        boolean isCode(String line) {
            Matcher m = FENCE.matcher(line.stripTrailing());
            boolean fence = m.matches();
            if (open == 0) {
                if (fence && !m.group(2).contains("`")) {
                    open = m.group(1).length();
                    return true;
                }
                return false;
            }
            if (fence && m.group(1).length() >= open && m.group(2).isBlank()) {
                open = 0;
            }
            return true;
        }
    }
}
