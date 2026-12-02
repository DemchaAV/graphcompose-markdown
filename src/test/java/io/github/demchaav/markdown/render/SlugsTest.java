package io.github.demchaav.markdown.render;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** GitHub-compatible heading-slug rules used for anchors and {@code #fragment} link resolution. */
class SlugsTest {

    @Test
    void slugifiesLikeGitHub() {
        assertThat(Slugs.slugify("My Heading")).isEqualTo("my-heading");
        assertThat(Slugs.slugify("Hello, World!")).isEqualTo("hello-world");
        assertThat(Slugs.slugify("Section 1")).isEqualTo("section-1");
        assertThat(Slugs.slugify("snake_case-kept")).isEqualTo("snake_case-kept");
        assertThat(Slugs.slugify("1. Typography and Text Formatting")).isEqualTo("1-typography-and-text-formatting");
        assertThat(Slugs.slugify("The run() method")).isEqualTo("the-run-method");
    }

    @Test
    void everySpaceBecomesAHyphenSoPunctuationBetweenWordsLeavesTwo() {
        assertThat(Slugs.slugify("Install & Run")).isEqualTo("install--run");
        assertThat(Slugs.slugify("C++ / Java")).isEqualTo("c--java");
        assertThat(Slugs.slugify("Q & A: session")).isEqualTo("q--a-session");
        assertThat(Slugs.slugify("  Spaced   Out  ")).isEqualTo("spaced---out");
        // A symbol dropped beside a space still leaves that space's hyphen.
        assertThat(Slugs.slugify("🚀 Getting started")).isEqualTo("-getting-started");
        assertThat(Slugs.slugify("Done ✅")).isEqualTo("done-");
    }

    @Test
    void onlyTheSpaceCharacterBecomesAHyphen() {
        assertThat(Slugs.slugify("Tab\there")).isEqualTo("tabhere");
        assertThat(Slugs.slugify("No break")).isEqualTo("nobreak");
    }

    @Test
    void lettersOfEveryScriptAndTheirMarksAreKept() {
        assertThat(Slugs.slugify("Привет мир")).isEqualTo("привет-мир");
        assertThat(Slugs.slugify("Ünïcödé — Straße")).isEqualTo("ünïcödé--straße");
        assertThat(Slugs.slugify("Café")).isEqualTo("café");
        assertThat(Slugs.slugify("日本語")).isEqualTo("日本語");
    }

    @Test
    void textWithNoSlugableCharactersIsEmpty() {
        assertThat(Slugs.slugify("###")).isEmpty();
        assertThat(Slugs.slugify("  ")).isEmpty();
        assertThat(Slugs.slugify("")).isEmpty();
        assertThat(Slugs.slugify(null)).isEmpty();
    }

    @Test
    void fragmentsArePercentDecodedAsUtf8() {
        assertThat(Slugs.decodeFragment("%D0%BF%D1%80%D0%B8%D0%B2%D0%B5%D1%82-%D0%BC%D0%B8%D1%80"))
                .isEqualTo("привет-мир");
        assertThat(Slugs.decodeFragment("install--run")).isEqualTo("install--run");
        assertThat(Slugs.decodeFragment("my%20heading")).isEqualTo("my heading");
        assertThat(Slugs.decodeFragment("mixed-%D0%BF-п")).isEqualTo("mixed-п-п");
    }

    @Test
    void aFragmentWhoseEscapesAreNotUtf8IsLeftAsItIs() {
        assertThat(Slugs.decodeFragment("100%")).isEqualTo("100%");
        assertThat(Slugs.decodeFragment("50%zz")).isEqualTo("50%zz");
        assertThat(Slugs.decodeFragment("%FF%FE")).isEqualTo("%FF%FE");
        assertThat(Slugs.decodeFragment("%D0")).isEqualTo("%D0");
    }
}
