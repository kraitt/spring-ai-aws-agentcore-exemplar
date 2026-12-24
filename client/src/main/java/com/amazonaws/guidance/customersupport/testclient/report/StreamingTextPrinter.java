package com.amazonaws.guidance.customersupport.testclient.report;

import java.io.PrintStream;

/**
 * Prints assistant text as it streams in, wrapped and indented.
 *
 * <p>
 * Text arrives split at whatever point the model happened to emit a delta -- mid-word as often
 * as not -- so the pieces cannot be wrapped one at a time. Words are held here until their end
 * is known and only then written, which is what makes the output wrap on word boundaries while
 * still appearing as the answer is produced rather than after it.
 *
 * <p>
 * Newlines the text carries are honoured: they end the current line, so an answer's own
 * paragraphs and list items survive the wrapping. Runs of spaces are collapsed, since the
 * wrapping decides the spacing from here on.
 */
class StreamingTextPrinter {

    /** Where a line is wrapped, counted from the first character after the indent. */
    private static final int WIDTH = 78;

    private static final String INDENT = "  ";

    private final PrintStream out;

    /** The word being read, held until its end is known so it can be wrapped as a unit. */
    private final StringBuilder word = new StringBuilder();

    /** Columns written to the current line, excluding the indent. */
    private int column;

    /** Whether the current line has had anything written to it. */
    private boolean lineOpen;

    /** Whether a space was read that has not been written yet, because no word followed. */
    private boolean pendingSpace;

    /** Whether anything at all has been printed, which is what suppresses leading blank lines. */
    private boolean started;

    StreamingTextPrinter(PrintStream out) {
        this.out = out;
    }

    /** @param text the next piece of assistant text, which may begin or end mid-word */
    void write(String text) {
        for (var index = 0; index < text.length(); index++) {
            var character = text.charAt(index);
            if (character == '\n') {
                flushWord();
                endLine();
            }
            else if (Character.isWhitespace(character)) {
                flushWord();
                // Only meaningful once a line has been started: a space at the head of a line
                // would be indentation the wrapping did not choose.
                pendingSpace = lineOpen;
            }
            else {
                word.append(character);
            }
        }
        // Printed rather than buffered, or the answer would appear in whatever chunks the
        // stream's buffer happened to hold.
        out.flush();
    }

    /** Writes whatever is still held and closes the line, leaving the printer ready to reuse. */
    void finish() {
        flushWord();
        if (lineOpen) {
            endLine();
        }
        out.flush();
        started = false;
    }

    /**
     * Writes the held word, wrapping first when it no longer fits.
     * <p>
     * A word longer than the line is written whole and allowed to overrun rather than being
     * broken: the long tokens in these answers are order ids and URLs, which are worth more
     * intact than the margin is.
     */
    private void flushWord() {
        if (word.isEmpty()) {
            return;
        }
        if (lineOpen && column + (pendingSpace ? 1 : 0) + word.length() > WIDTH) {
            endLine();
        }
        if (!lineOpen) {
            out.print(INDENT);
            lineOpen = true;
            started = true;
            column = 0;
            pendingSpace = false;
        }
        if (pendingSpace) {
            out.print(' ');
            column++;
        }
        out.print(word);
        column += word.length();
        word.setLength(0);
        pendingSpace = false;
    }

    /**
     * Ends the current line.
     * <p>
     * A closed line ended again is a blank line, which is how a paragraph break in the text
     * comes through -- but only once something has been printed, so newlines the answer opens
     * with do not push it down the screen.
     */
    private void endLine() {
        if (!lineOpen && !started) {
            return;
        }
        out.println();
        lineOpen = false;
        column = 0;
        pendingSpace = false;
    }
}
