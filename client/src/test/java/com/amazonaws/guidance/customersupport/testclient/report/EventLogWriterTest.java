package com.amazonaws.guidance.customersupport.testclient.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class EventLogWriterTest {

    @Test
    void recordsFramesWithAPrefixSayingWhatKindTheyWere(@TempDir Path dir) throws Exception {
        Path file;
        try (var writer = EventLogWriter.open(dir, "What is the status of my recent orders?")) {
            writer.onSseFrame("{\"event\": {}}");
            writer.onNonSseLine("{\"response\": \"hi\"}");
            file = writer.logFile();
        }

        assertThat(Files.readString(file))
                .contains("Streaming events log for query: What is the status of my recent orders?")
                .contains("EVENT: {\"event\": {}}")
                .contains("NON-SSE: {\"response\": \"hi\"}");
    }

    @Test
    void createsTheLogDirectoryIfItIsMissing(@TempDir Path dir) throws Exception {
        var nested = dir.resolve("a/b/c");

        try (var writer = EventLogWriter.open(nested, "q")) {
            assertThat(writer.logFile()).exists();
            assertThat(writer.logFile().getFileName().toString()).startsWith("streaming_events_").endsWith(".log");
        }
    }
}
