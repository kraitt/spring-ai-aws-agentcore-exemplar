package com.amazonaws.guidance.customersupport.testclient.report;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ScreenshotWriterTest {

    /** The eight-byte PNG signature, base64-encoded. Enough to prove the bytes round-trip. */
    private static final String PNG_DATA_URL = "data:image/png;base64,iVBORw0KGgo=";

    private static final byte[] PNG_BYTES =
            { (byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A };

    @TempDir
    private Path tempDir;

    @Test
    void decodesTheDataUrlBackToThePngItCameFrom() throws IOException {
        var writer = new ScreenshotWriter(tempDir);

        writer.onScreenshot("https://example.com", 1456, 819, PNG_DATA_URL);

        assertThat(writer.written()).singleElement().satisfies(file -> {
            assertThat(file).hasParent(tempDir).hasExtension("png");
            assertThat(Files.readAllBytes(file)).isEqualTo(PNG_BYTES);
        });
        assertThat(writer.failures()).isEmpty();
    }

    @Test
    void givesEveryImageInATurnItsOwnFile() {
        var writer = new ScreenshotWriter(tempDir);

        writer.onScreenshot("https://example.com", 1456, 819, PNG_DATA_URL);
        writer.onScreenshot("https://example.org", 1456, 819, PNG_DATA_URL);

        assertThat(writer.written()).hasSize(2).doesNotHaveDuplicates();
    }

    /** Nothing is created for a turn that captured nothing. */
    @Test
    void leavesTheDirectoryAloneUntilThereIsSomethingToPutInIt() {
        var unused = tempDir.resolve("screenshots");

        new ScreenshotWriter(unused);

        assertThat(unused).doesNotExist();
    }

    @Test
    void createsTheDirectoryOnFirstImage() {
        var nested = tempDir.resolve("screenshots");

        new ScreenshotWriter(nested).onScreenshot("https://example.com", 1, 1, PNG_DATA_URL);

        assertThat(nested).isDirectory();
    }

    /**
     * Recorded, not thrown. The answer this image arrived with is worth keeping even when the
     * image is not.
     */
    @Test
    void reportsAFrameThatIsNotAPngDataUrlWithoutFailingTheTurn() {
        var writer = new ScreenshotWriter(tempDir);

        writer.onScreenshot("https://example.com", 1, 1, "https://example.com/not-a-data-url.png");

        assertThat(writer.written()).isEmpty();
        assertThat(writer.failures()).singleElement()
            .asString()
            .contains("https://example.com")
            .contains("not a PNG data URL");
    }

    @Test
    void reportsAFrameThatCarriedNoImageAtAll() {
        var writer = new ScreenshotWriter(tempDir);

        writer.onScreenshot("https://example.com", 1, 1, null);

        assertThat(writer.written()).isEmpty();
        assertThat(writer.failures()).hasSize(1);
    }

    @Test
    void reportsBase64ThatCannotBeDecoded() {
        var writer = new ScreenshotWriter(tempDir);

        writer.onScreenshot("https://example.com", 1, 1, "data:image/png;base64,not valid base64!!");

        assertThat(writer.written()).isEmpty();
        assertThat(writer.failures()).singleElement().asString().contains("not valid base64");
    }
}
