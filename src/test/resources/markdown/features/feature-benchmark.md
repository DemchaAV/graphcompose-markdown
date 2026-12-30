---
title: Feature Benchmark
subtitle: What the rendering benchmark leaves out
author: GraphCompose Markdown
date: 2026-12-30
---

[TOC]

# Feature Benchmark

This document holds the features that the rendering benchmark leaves out. Each section says
what the Markdown asks for, and the tests check that the PDF and the DOCX give it.

## 1. Links and Anchors

A bare address becomes a link: https://example.com/docs, and so does an email address,
support@example.com. A www address links too: www.example.org.

### Install & Run

Text under the first heading called Install & Run.

### Install & Run

Text under the second heading with the same text.

### Heading with a [link](https://example.com/heading)

Jump to [Install & Run](#install--run), to [the second Install & Run](#install--run-1),
to [the custom blocks](#4-custom-blocks) and to [the heading with a link](#heading-with-a-link).

## 2. Lists and Tasks

7. Item seven has **bold**, *italic*, `code` and a [link](https://example.com/list).
8. Item eight holds blocks:

   > A quote inside an item.

   ```text
   code inside an item
   ```

   - a nested bullet with ~~strike~~
     - a deeper bullet
9. Item nine ends the list.

- [x] A done task with **bold**
- [ ] An open task
  - [x] A nested done task
  - [ ] A nested open task with `code`
    - [ ] A third-level task

## 3. Code Fences

~~~python
def greet(name):
    # a comment
    return f"Hello, {name}"
~~~

```kotlin
fun main() = println("Kotlin says hello")
```

```yaml
key: value
items: [1, 2]
```

```
Priority: 🔴 blocker  🟡 important  🟢 nice to have
```

## 4. Custom Blocks

:::callout note
A note callout.
:::

:::callout info
An info callout.
:::

:::callout tip
A tip callout.
:::

:::callout success
A success callout.
:::

:::callout warning
A warning callout.
:::

:::callout caution
A caution callout.
:::

:::callout error
An error callout.
:::

:::callout danger
A danger callout.
:::

:::callout
A callout with no variant.
:::

:::callout purple
A callout with an unknown variant.
:::

:::sidebar
An unknown block type falls back to the callout style.
:::

:::callout warning
The outer callout holds a rule, a table, a list, code and a nested callout.

***

| Key | Value |
|-----|-------|
| inside | a callout |

- a list item in a callout
- a second item

```java
int answer = 42;
```

:::callout info
The middle callout has a note.[^callout]

:::callout success
The innermost callout.
:::
:::
:::

## 5. Alerts

> [!NOTE]
> A note alert.

> [!TIP]
> A tip alert.

> [!IMPORTANT]
> An important alert with a list and a table:
>
> - the first point
> - the second point
>
> | Alert | Table |
> |-------|-------|
> | row   | one   |

> [!WARNING]
> A warning alert.

> [!CAUTION]
> A caution alert.

## 6. Quotes, Rules and Tables in Blocks

> A quote above a rule.
>
> ---
>
> A quote below the rule.
>
> > A nested quote.

> | Quoted | Table |
> |:-------|------:|
> | left   | right |

- A list item holding a table:

  | In | List |
  |----|------|
  | x  | y    |

- A list item with an inline ![tiny dot](images/tiny.png) image.
- A list item with a block image:

  ![A small square in a list](images/square.png)

| Picture | Text |
|---------|------|
| ![square in a cell](images/square.png) | an image in a table cell |

## 7. Footnotes in Blocks

A paragraph with a note.[^plain] A note of two paragraphs.[^long]

> A quote with a note.[^quote]

- A list item with a note.[^item]

| Cell | Note |
|------|------|
| a cell | with a note[^cell] |

:::callout info
A callout with a note.[^block]
:::

An undefined reference [^missing] stays as text.

[^plain]: The paragraph's note.
[^long]: The first paragraph of the long note.

    The second paragraph of the long note.
[^quote]: The quote's note.
[^item]: The list item's note.
[^cell]: The table cell's note.
[^block]: The callout's note.
[^callout]: The nested callout's note.

## 8. Images and Alt Text

![A small square picture](images/square.png)

An inline ![tiny dot](images/tiny.png) image in a sentence.

![A vector drawing](images/vector.svg)

![A damaged picture](images/corrupt.png)

![A missing picture](images/no-such-file.png)

![](images/no-such-either.png)

## 9. Emoji

Shortcodes: :rocket: :white_check_mark: :heart: and an unknown :definitelynotanemoji:.
A link with an emoji: [:star: starred](https://example.com/star).
Typed emoji: 🚀 ✅ 🎉.
Not in the set: 👍🏽 1️⃣ 🇺🇦.
Geometric shapes: 🔴 🟢 🟡 🟥 🟩 🔺 🔶 🔷 ⭐.

| Status | Shape |
|--------|-------|
| blocker | 🔴 |
| done | 🟢 |

## 10. Hard Breaks

A backslash break\
and its second line.

An HTML break<br>and its second line.

Two trailing spaces  
and their second line.

- An item's first line\
  and its second line.

> A quote's first line\
> and its second line.

### A heading's first line<br>and its second line

| Cell |
|------|
| a cell's first line<br>and its second line |

A footnote with a break.[^break]

[^break]: The note's first line\
    and its second line.

## 11. HTML and Characters

<div class="box">
A raw HTML block.
</div>

<!-- a comment -->

A private-use character  here and a tab	here.

## 12. Mixed Scripts

Latin, Кириллица, Ελληνικά, العربية and 日本語 in one line.

Привет: a line that starts in Cyrillic and ends in العربية.

| Script | Sample |
|--------|--------|
| Greek | αβγ δέλτα |
| Arabic | in a cell: مرحبا |

## 13. Punctuation

"Straight quotes" -- a dash --- and an ellipsis... don't change by default; `--flag "x"` is code.

## 14. A Long Table in a Quote

> | # | Long quoted table | Note |
> |---|-------------------|------|
> | 1 | Row 1 of the long table in a quote | note 1 |
> | 2 | Row 2 of the long table in a quote | note 2 |
> | 3 | Row 3 of the long table in a quote | note 3 |
> | 4 | Row 4 of the long table in a quote | note 4 |
> | 5 | Row 5 of the long table in a quote | note 5 |
> | 6 | Row 6 of the long table in a quote | note 6 |
> | 7 | Row 7 of the long table in a quote | note 7 |
> | 8 | Row 8 of the long table in a quote | note 8 |
> | 9 | Row 9 of the long table in a quote | note 9 |
> | 10 | Row 10 of the long table in a quote | note 10 |
> | 11 | Row 11 of the long table in a quote | note 11 |
> | 12 | Row 12 of the long table in a quote | note 12 |
> | 13 | Row 13 of the long table in a quote | note 13 |
> | 14 | Row 14 of the long table in a quote | note 14 |
> | 15 | Row 15 of the long table in a quote | note 15 |
> | 16 | Row 16 of the long table in a quote | note 16 |
> | 17 | Row 17 of the long table in a quote | note 17 |
> | 18 | Row 18 of the long table in a quote | note 18 |
> | 19 | Row 19 of the long table in a quote | note 19 |
> | 20 | Row 20 of the long table in a quote | note 20 |
> | 21 | Row 21 of the long table in a quote | note 21 |
> | 22 | Row 22 of the long table in a quote | note 22 |
> | 23 | Row 23 of the long table in a quote | note 23 |
> | 24 | Row 24 of the long table in a quote | note 24 |
> | 25 | Row 25 of the long table in a quote | note 25 |
> | 26 | Row 26 of the long table in a quote | note 26 |
> | 27 | Row 27 of the long table in a quote | note 27 |
> | 28 | Row 28 of the long table in a quote | note 28 |
> | 29 | Row 29 of the long table in a quote | note 29 |
> | 30 | Row 30 of the long table in a quote | note 30 |
> | 31 | Row 31 of the long table in a quote | note 31 |
> | 32 | Row 32 of the long table in a quote | note 32 |
> | 33 | Row 33 of the long table in a quote | note 33 |
> | 34 | Row 34 of the long table in a quote | note 34 |
> | 35 | Row 35 of the long table in a quote | note 35 |
> | 36 | Row 36 of the long table in a quote | note 36 |
> | 37 | Row 37 of the long table in a quote | note 37 |
> | 38 | Row 38 of the long table in a quote | note 38 |
> | 39 | Row 39 of the long table in a quote | note 39 |
> | 40 | Row 40 of the long table in a quote | note 40 |
> | 41 | Row 41 of the long table in a quote | note 41 |
> | 42 | Row 42 of the long table in a quote | note 42 |
> | 43 | Row 43 of the long table in a quote | note 43 |
> | 44 | Row 44 of the long table in a quote | note 44 |
> | 45 | Row 45 of the long table in a quote | note 45 |
> | 46 | Row 46 of the long table in a quote | note 46 |
> | 47 | Row 47 of the long table in a quote | note 47 |
> | 48 | Row 48 of the long table in a quote | note 48 |
> | 49 | Row 49 of the long table in a quote | note 49 |
> | 50 | Row 50 of the long table in a quote | note 50 |
> | 51 | Row 51 of the long table in a quote | note 51 |
> | 52 | Row 52 of the long table in a quote | note 52 |
> | 53 | Row 53 of the long table in a quote | note 53 |
> | 54 | Row 54 of the long table in a quote | note 54 |
> | 55 | Row 55 of the long table in a quote | note 55 |
> | 56 | Row 56 of the long table in a quote | note 56 |
> | 57 | Row 57 of the long table in a quote | note 57 |
> | 58 | Row 58 of the long table in a quote | note 58 |
> | 59 | Row 59 of the long table in a quote | note 59 |
> | 60 | Row 60 of the long table in a quote | note 60 |

## 15. Right to Left

مرحبا بالعالم. This paragraph starts with Arabic, so it reads from right to left.
