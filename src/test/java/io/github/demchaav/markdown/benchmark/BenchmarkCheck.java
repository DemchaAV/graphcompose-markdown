package io.github.demchaav.markdown.benchmark;

import java.util.ArrayList;
import java.util.List;

/**
 * One requirement on the rendered benchmark, with a stable id. A check can look at several
 * renderings, and it describes the same failure in the same words in each of them.
 */
public final class BenchmarkCheck {

    /** What a check looks at. None of these compares page images. */
    public enum Reads {
        /** Whether the output could be written at all. */
        RENDER,
        /** Text as a reader application extracts it. This does not show what was drawn. */
        EXTRACTED_TEXT,
        /** Characters in the PDF drawing commands. They do not show shaping or order. */
        DRAWN_CHARACTERS,
        /** Positions, sizes, fonts and drawing order on the PDF page. */
        POSITIONS,
        /** The pages of the PDF. */
        PAGES,
        /** PDF links and outline, or the OOXML of the DOCX. Not how Word shows the file. */
        STRUCTURE,
        /** Positions in the PDF and the OOXML of the DOCX, for a check that covers both. */
        POSITIONS_AND_STRUCTURE,
        /** Whether strict mode refuses content that the PDF replaces or leaves as source. */
        STRICT_MODE
    }

    /** Describes the failure, or returns {@code null} if there is none. */
    @FunctionalInterface
    public interface Observer<T> {
        String observe(T output) throws Exception;
    }

    /** What a check found in one rendering. */
    public sealed interface Result permits Passed, Failed, NotReached, Broken {
        String target();
    }

    public record Passed(String target) implements Result {
    }

    public record Failed(String target, String observation) implements Result {
    }

    /** There was no output to look at, because of {@code renderFailure}. */
    public record NotReached(String target, String renderFailure) implements Result {
    }

    /** The check itself threw. This is never a known failure. */
    public record Broken(String target, Exception cause) implements Result {
    }

    private final String id;
    private final Reads reads;
    private final String requirement;
    private final List<Result> results = new ArrayList<>();

    public BenchmarkCheck(String id, Reads reads, String requirement) {
        this.id = id;
        this.reads = reads;
        this.requirement = requirement;
    }

    public String id() {
        return id;
    }

    public Reads reads() {
        return reads;
    }

    public String requirement() {
        return requirement;
    }

    public List<Result> results() {
        return results;
    }

    /** Looks at each rendering. One without output is recorded, never skipped. */
    public <T> BenchmarkCheck on(List<Rendering<T>> renderings, Observer<T> observer) {
        for (Rendering<T> rendering : renderings) {
            if (rendering.failure() != null) {
                results.add(new NotReached(rendering.target(), rendering.failure()));
                continue;
            }
            try {
                String observation = observer.observe(rendering.output());
                results.add(observation == null
                        ? new Passed(rendering.target())
                        : new Failed(rendering.target(), observation));
            } catch (Exception e) {
                results.add(new Broken(rendering.target(), e));
            }
        }
        return this;
    }

    /** Requires each rendering to have output. */
    public <T> BenchmarkCheck rendered(List<Rendering<T>> renderings) {
        for (Rendering<T> rendering : renderings) {
            results.add(rendering.failure() == null
                    ? new Passed(rendering.target())
                    : new Failed(rendering.target(), rendering.failure()));
        }
        return this;
    }
}
