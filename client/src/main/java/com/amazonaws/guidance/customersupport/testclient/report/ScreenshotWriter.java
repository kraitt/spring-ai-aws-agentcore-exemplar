package com.amazonaws.guidance.customersupport.testclient.report;

import com.amazonaws.guidance.customersupport.testclient.invoke.InvocationEventListener;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

/**
 * Writes each page the supervisor captured to a PNG beside the event log.
 *
 * <p>
 * The image arrives as a data URL, which is convenient on the wire and useless in a terminal.
 * This decodes it back to bytes and puts it somewhere a human can open, which is the only way
 * the browser tool can be checked end to end from the command line.
 *
 * <p>
 * A frame it cannot decode is recorded as a failure rather than thrown: the answer the
 * screenshot came with arrived perfectly well, and losing it over a malformed image would be a
 * poor trade.
 */
public class ScreenshotWriter implements InvocationEventListener {

    private static final DateTimeFormatter TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    /** The only prefix the supervisor sends, and the only one worth decoding blind. */
    private static final String PNG_DATA_URL_PREFIX = "data:image/png;base64,";

    private final Path directory;

    private final List<Path> written = new ArrayList<>();

    private final List<String> failures = new ArrayList<>();

    /** @param directory where to write, created on first use rather than up front */
    public ScreenshotWriter(Path directory) {
        this.directory = directory;
    }

    /** @return the files written, in the order the frames arrived */
    public List<Path> written() {
        return List.copyOf(written);
    }

    /** @return one message per frame that could not be written, empty when all were */
    public List<String> failures() {
        return List.copyOf(failures);
    }

    @Override
    public void onScreenshot(String url, Integer width, Integer height, String dataUrl) {
        if (dataUrl == null || !dataUrl.startsWith(PNG_DATA_URL_PREFIX)) {
            failures.add("Screenshot of %s was not a PNG data URL".formatted(url));
            return;
        }
        try {
            var bytes = Base64.getDecoder().decode(dataUrl.substring(PNG_DATA_URL_PREFIX.length()));
            Files.createDirectories(directory);
            var file = directory.resolve("screenshot_%s_%d.png".formatted(LocalDateTime.now().format(TIMESTAMP),
                    written.size() + 1));
            Files.write(file, bytes);
            written.add(file);
        }
        catch (IllegalArgumentException ex) {
            failures.add("Screenshot of %s was not valid base64: %s".formatted(url, ex.getMessage()));
        }
        catch (IOException ex) {
            // Wrapped rather than added to the failures: a directory that cannot be written to
            // will fail for the event log as well, and that is worth stopping for.
            throw new UncheckedIOException("Failed to write a screenshot into " + directory, ex);
        }
    }
}
