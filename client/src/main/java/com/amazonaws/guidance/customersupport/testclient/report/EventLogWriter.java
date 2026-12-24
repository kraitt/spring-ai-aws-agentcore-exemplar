package com.amazonaws.guidance.customersupport.testclient.report;

import com.amazonaws.guidance.customersupport.testclient.invoke.InvocationEventListener;

import java.io.BufferedWriter;
import java.io.Closeable;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Writes every frame of one invocation to its own log file, one frame per line with the
 * prefix that says what kind it was.
 */
public class EventLogWriter implements InvocationEventListener, Closeable {

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private final BufferedWriter writer;

    private final Path logFile;

    private EventLogWriter(BufferedWriter writer, Path logFile) {
        this.writer = writer;
        this.logFile = logFile;
    }

    /**
     * @param logDir the directory to write into, created if absent
     * @param query the prompt this invocation sent, recorded in the header
     * @return an open writer, which the caller must close
     * @throws UncheckedIOException when the file cannot be created
     */
    public static EventLogWriter open(Path logDir, String query) {
        try {
            Files.createDirectories(logDir);
            var logFile = logDir.resolve("streaming_events_%s.log".formatted(LocalDateTime.now().format(TIMESTAMP)));
            var writer = Files.newBufferedWriter(logFile, StandardCharsets.UTF_8);
            writer.write("Streaming events log for query: " + query);
            writer.newLine();
            writer.write("=".repeat(80));
            writer.newLine();
            writer.flush();
            return new EventLogWriter(writer, logFile);
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Failed to open an event log in " + logDir, ex);
        }
    }

    public Path logFile() {
        return logFile;
    }

    @Override
    public void onSseFrame(String data) {
        write("EVENT: " + data);
    }

    @Override
    public void onNonSseLine(String line) {
        write("NON-SSE: " + line);
    }

    @Override
    public void onMalformedFrame(String line, Exception cause) {
        write("MALFORMED: " + line);
    }

    private void write(String line) {
        try {
            writer.write(line);
            writer.newLine();
            // Flushed per frame so a run killed part way still leaves a usable log, which is
            // the whole point of writing one.
            writer.flush();
        }
        catch (IOException ex) {
            throw new UncheckedIOException("Failed to write to " + logFile, ex);
        }
    }

    @Override
    public void close() throws IOException {
        writer.close();
    }
}
