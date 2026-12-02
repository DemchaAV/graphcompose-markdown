package io.github.demchaav.markdown.containers;

import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static io.github.demchaav.markdown.containers.Containers.THEME;
import static io.github.demchaav.markdown.containers.Containers.TOLERANCE;
import static io.github.demchaav.markdown.containers.Containers.composer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.offset;

/**
 * Bulleted, numbered and task lists space their items alike: the distance from one item to the
 * next does not depend on the kind of marker, at any nesting level, for one-, two- and
 * three-digit numbers, in PDF and DOCX. Loose lists keep their wider spacing, again alike for
 * every kind. Before, the blank gap after a bullet or a checkbox had no style of its own, took
 * the engine's larger default font and made those lines taller than a numbered item's line.
 * Fonts are pinned so the measurements do not depend on the theme's font choice.
 */
class ListItemSpacingTest {

    private static final MarkdownTheme PINNED = pinFonts(THEME);

    /** Single-line items at three levels; each pair of tokens names two consecutive siblings. */
    private static final String TIGHT = """
            - ZBTONEA one
            - ZBTONEB two
              - ZBTTWOA three
              - ZBTTWOB four
                - ZBTTHREEA five
                - ZBTTHREEB six

            ZSEPA

            1. ZNTONEA one
            2. ZNTONEB two
               1. ZNTTWOA three
               2. ZNTTWOB four
                  1. ZNTTHREEA five
                  2. ZNTTHREEB six

            ZSEPB

            10. ZNTENA ten
            11. ZNTENB eleven

            ZSEPC

            100. ZNHUNDREDA hundred
            101. ZNHUNDREDB hundred and one

            ZSEPD

            - [ ] ZTTONEA one
            - [x] ZTTONEB two
              - [ ] ZTTTWOA three
              - [x] ZTTTWOB four
                - [ ] ZTTTHREEA five
                - [ ] ZTTTHREEB six
            """;

    private static final String LOOSE = """
            - ZBLA one

            - ZBLB two

            ZSEPA

            1. ZNLA one

            2. ZNLB two

            ZSEPB

            100. ZNLHUNDREDA hundred

            101. ZNLHUNDREDB hundred and one

            ZSEPC

            - [ ] ZTLA one

            - [x] ZTLB two
            """;

    /** The distance between two consecutive items, in points, read from one output format. */
    interface Steps {
        double between(String first, String second);
    }

    enum Format {
        PDF(14.17) {
            @Override
            Steps read(String markdown) {
                PdfMarks marks = PdfMarks.read(composer(PINNED).render(markdown).toPdfBytes());
                return (first, second) -> {
                    PdfMarks.Glyph a = glyph(marks, first);
                    PdfMarks.Glyph b = glyph(marks, second);
                    assertThat(b.page()).as("%s and %s are on one page", first, second).isEqualTo(a.page());
                    return a.baseline() - b.baseline();
                };
            }
        },
        DOCX(14.15) {
            @Override
            Steps read(String markdown) {
                Document document = documentXml(composer(PINNED).render(markdown).toDocxBytes());
                return (first, second) -> {
                    Element a = paragraph(document, first);
                    Element b = paragraph(document, second);
                    assertThat(nextParagraph(a)).as("%s is followed directly by %s", first, second).isSameAs(b);
                    return (spacing(a, "after") + spacing(b, "before") + spacing(b, "line")) / 20.0;
                };
            }
        };

        /** The distance between tight items in this format, in points (pinned fonts). */
        final double tightStep;

        Format(double tightStep) {
            this.tightStep = tightStep;
        }

        abstract Steps read(String markdown);
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void tightBulletedNumberedAndTaskItemsShareTheirSpacingAtEveryLevel(Format format) {
        Steps steps = format.read(TIGHT);
        for (String level : List.of("ONE", "TWO", "THREE")) {
            double bullets = steps.between("ZBT" + level + "A", "ZBT" + level + "B");
            double numbers = steps.between("ZNT" + level + "A", "ZNT" + level + "B");
            double tasks = steps.between("ZTT" + level + "A", "ZTT" + level + "B");
            assertThat(bullets).as("level %s: bullets %.2f vs numbers %.2f", level, bullets, numbers)
                    .isCloseTo(numbers, offset(TOLERANCE));
            assertThat(tasks).as("level %s: tasks %.2f vs numbers %.2f", level, tasks, numbers)
                    .isCloseTo(numbers, offset(TOLERANCE));
            // Pinned too, so all three kinds cannot grow together: a body line of the pinned
            // sans font plus the list's item spacing, as the numbered items had it before.
            assertThat(numbers).as("level %s: numbers %.2f", level, numbers)
                    .isCloseTo(format.tightStep, offset(TOLERANCE));
        }
    }

    @Test
    void tasksAndBulletsInAQuoteKeepTheSpacingOfNumbersInPdf() {
        Steps steps = Format.PDF.read("""
                > - ZQBA one
                > - ZQBB two
                >
                > 1. ZQNA one
                > 2. ZQNB two
                >
                > - [ ] ZQTA one
                > - [x] ZQTB two
                """);
        double numbers = steps.between("ZQNA", "ZQNB");
        assertThat(steps.between("ZQBA", "ZQBB")).as("bullets in a quote").isCloseTo(numbers, offset(TOLERANCE));
        assertThat(steps.between("ZQTA", "ZQTB")).as("tasks in a quote").isCloseTo(numbers, offset(TOLERANCE));
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void twoAndThreeDigitNumbersKeepTheSpacingOfBullets(Format format) {
        Steps steps = format.read(TIGHT);
        double bullets = steps.between("ZBTONEA", "ZBTONEB");
        for (String[] pair : List.of(new String[] {"ZNTONEA", "ZNTONEB"}, new String[] {"ZNTENA", "ZNTENB"},
                new String[] {"ZNHUNDREDA", "ZNHUNDREDB"})) {
            double numbers = steps.between(pair[0], pair[1]);
            assertThat(numbers).as("%s: numbers %.2f vs bullets %.2f", pair[0], numbers, bullets)
                    .isCloseTo(bullets, offset(TOLERANCE));
        }
    }

    @ParameterizedTest
    @EnumSource(Format.class)
    void looseItemsAreFurtherApartThanTightOnesAndAlikeForEveryKind(Format format) {
        Steps tight = format.read(TIGHT);
        Steps loose = format.read(LOOSE);
        double tightStep = tight.between("ZNTONEA", "ZNTONEB");
        double bullets = loose.between("ZBLA", "ZBLB");
        double numbers = loose.between("ZNLA", "ZNLB");
        double hundreds = loose.between("ZNLHUNDREDA", "ZNLHUNDREDB");
        double tasks = loose.between("ZTLA", "ZTLB");
        double wider = PINNED.tokens().spacing().blockSpacing() - PINNED.tokens().spacing().listItemSpacing();
        assertThat(numbers - tightStep).as("loose numbers %.2f vs tight %.2f", numbers, tightStep)
                .isCloseTo(wider, offset(TOLERANCE));
        assertThat(bullets).as("loose bullets %.2f vs numbers %.2f", bullets, numbers)
                .isCloseTo(numbers, offset(TOLERANCE));
        assertThat(hundreds).as("loose three-digit numbers %.2f vs numbers %.2f", hundreds, numbers)
                .isCloseTo(numbers, offset(TOLERANCE));
        assertThat(tasks).as("loose tasks %.2f vs numbers %.2f", tasks, numbers)
                .isCloseTo(numbers, offset(TOLERANCE));
    }

    private static MarkdownTheme pinFonts(MarkdownTheme base) {
        MarkdownTokens tokens = base.tokens();
        return MarkdownTheme.builder(base).tokens(tokens.withTypography(tokens.typography()
                .withBodyFamily(FontFamily.SANS)
                .withHeadingFamily(FontFamily.SANS)
                .withCodeFamily(FontFamily.MONO))).build();
    }

    private static PdfMarks.Glyph glyph(PdfMarks marks, String token) {
        List<PdfMarks.Glyph> found = marks.find(token);
        assertThat(found).as("%s is drawn", token).isNotNull().isNotEmpty();
        return found.get(0);
    }

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private static Document documentXml(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(true);
                    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(zip.readAllBytes()));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("not a readable DOCX", e);
        }
        throw new IllegalStateException("no word/document.xml");
    }

    /** The paragraph whose text contains {@code token}. */
    private static Element paragraph(Document document, String token) {
        NodeList paragraphs = document.getElementsByTagNameNS(W, "p");
        for (int i = 0; i < paragraphs.getLength(); i++) {
            if (paragraphs.item(i).getTextContent().contains(token)) {
                return (Element) paragraphs.item(i);
            }
        }
        throw new AssertionError(token + " is not in the DOCX");
    }

    private static Node nextParagraph(Element paragraph) {
        Node next = paragraph.getNextSibling();
        while (next != null && !(next instanceof Element)) {
            next = next.getNextSibling();
        }
        return next;
    }

    /** A {@code w:spacing} attribute of the paragraph, in twips; 0 when it is not set. */
    private static int spacing(Element paragraph, String attribute) {
        NodeList found = paragraph.getElementsByTagNameNS(W, "spacing");
        for (int i = 0; i < found.getLength(); i++) {
            Element spacing = (Element) found.item(i);
            if (spacing.getParentNode().getLocalName().equals("pPr")) {
                String value = spacing.getAttributeNS(W, attribute);
                return value.isEmpty() ? 0 : Integer.parseInt(value);
            }
        }
        return 0;
    }
}
