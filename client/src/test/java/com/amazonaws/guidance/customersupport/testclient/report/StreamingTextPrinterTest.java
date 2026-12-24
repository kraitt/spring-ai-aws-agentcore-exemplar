package com.amazonaws.guidance.customersupport.testclient.report;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import static org.assertj.core.api.Assertions.assertThat;

class StreamingTextPrinterTest {

    private final ByteArrayOutputStream captured = new ByteArrayOutputStream();

    private final StreamingTextPrinter printer = new StreamingTextPrinter(
            new PrintStream(captured, true, StandardCharsets.UTF_8));

    private String output() {
        return captured.toString(StandardCharsets.UTF_8);
    }

    private String[] lines() {
        return output().split("\\R", -1);
    }

    @Test
    void indentsTheTextItPrints() {
        printer.write("hello");
        printer.finish();

        assertThat(lines()[0]).isEqualTo("  hello");
    }

    @Test
    void joinsWordsSplitAcrossDeltas() {
        printer.write("I'll get");
        printer.write(" personalized recommendations");
        printer.finish();

        assertThat(lines()[0]).isEqualTo("  I'll get personalized recommendations");
    }

    @Test
    void wrapsOnWordBoundaries() {
        printer.write(("word ".repeat(30)).strip());
        printer.finish();

        for (String line : lines()) {
            assertThat(line.length()).isLessThanOrEqualTo(80);
        }
        // Wrapped, not broken: no line ends or starts inside "word".
        assertThat(output()).doesNotContain("wor\n").doesNotContain("\n  ord");
    }

    /**
     * The stream splits wherever the model happened to emit a delta, so a word can arrive one
     * character at a time. Wrapping must be decided on the whole word regardless.
     */
    @Test
    void wrapsTheSameWayWhateverThePiecesAre() {
        var text = "word ".repeat(30).strip();
        text.chars().forEach(character -> printer.write(String.valueOf((char) character)));
        printer.finish();
        var characterByCharacter = output();

        captured.reset();
        printer.write(text);
        printer.finish();

        assertThat(characterByCharacter).isEqualTo(output());
    }

    @Test
    void keepsTheParagraphsTheAnswerCarries() {
        printer.write("First paragraph.\n\nSecond paragraph.");
        printer.finish();

        assertThat(lines()).startsWith("  First paragraph.", "", "  Second paragraph.");
    }

    @Test
    void indentsEachLineOfAMultiLineAnswer() {
        printer.write("**1. Order #o001**\n**2. Order #o002**");
        printer.finish();

        assertThat(lines()).startsWith("  **1. Order #o001**", "  **2. Order #o002**");
    }

    @Test
    void doesNotOpenWithBlankLinesWhenTheAnswerDoes() {
        printer.write("\n\nhello");
        printer.finish();

        assertThat(lines()[0]).isEqualTo("  hello");
    }

    @Test
    void endsWithASingleNewlineWhateverTheAnswerEndsWith() {
        printer.write("hello\n");
        printer.finish();

        assertThat(output()).isEqualTo("  hello%n".formatted());
    }

    @Test
    void printsNothingWhenNothingWasWritten() {
        printer.finish();

        assertThat(output()).isEmpty();
    }

    /** An order id or URL is worth more whole than the margin is. */
    @Test
    void letsAWordLongerThanTheLineOverrun() {
        var token = "x".repeat(120);
        printer.write(token);
        printer.finish();

        assertThat(lines()[0]).isEqualTo("  " + token);
    }

    @Test
    void startsAFreshAnswerAfterFinishing() {
        printer.write("first");
        printer.finish();
        printer.write("second");
        printer.finish();

        assertThat(lines()).startsWith("  first", "  second");
    }
}
