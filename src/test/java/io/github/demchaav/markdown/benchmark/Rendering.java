package io.github.demchaav.markdown.benchmark;

import java.util.concurrent.Callable;
import java.util.regex.Pattern;

/** One output of the library, or the failure that happened instead. */
public record Rendering<T>(String target, T output, String failure) {

    private static final Pattern NUMBER = Pattern.compile("\\d+(\\.\\d+)?");

    public static <T> Rendering<T> of(String target, Callable<T> render) {
        try {
            return new Rendering<>(target, render.call(), null);
        } catch (Exception e) {
            return new Rendering<>(target, null, describe(e));
        }
    }

    /**
     * The exception class and its message, with every number replaced by {@code #}. Sizes in the
     * message change when another item changes fonts, widths or indents, and JDKs do not all print
     * fractions alike; the cause stays the same.
     */
    static String describe(Exception e) {
        String message = NUMBER.matcher(String.valueOf(e.getMessage())).replaceAll("#");
        return e.getClass().getName() + ": " + message.replaceAll("\\s+", " ").strip();
    }
}
