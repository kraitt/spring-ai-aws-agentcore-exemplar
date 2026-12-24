package com.amazonaws.guidance.customersupport.testclient.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class RepositoryRootTest {

    @TempDir
    private Path tempDir;

    @Test
    void findsTheRootFromADirectoryBelowIt() throws IOException {
        var root = checkout();
        var below = Files.createDirectories(root.resolve("client/target"));

        assertThat(RepositoryRoot.findFrom(below)).contains(root);
    }

    @Test
    void findsTheRootFromTheRootItself() throws IOException {
        var root = checkout();

        assertThat(RepositoryRoot.findFrom(root)).contains(root);
    }

    @Test
    void findsTheRootFromTheJarThatWasLaunched() throws IOException {
        // The code source is a file rather than a directory, so the walk has to start by
        // stepping up out of it.
        var root = checkout();
        var jar = Files.createFile(Files.createDirectories(root.resolve("client/target")).resolve("client-1.0.0.jar"));

        assertThat(RepositoryRoot.findFrom(jar)).contains(root);
    }

    @Test
    void stopsAtTheNearestRootWhenOneIsNestedInAnother() throws IOException {
        var outer = checkout();
        var inner = checkout(outer.resolve("vendored"));

        assertThat(RepositoryRoot.findFrom(inner)).contains(inner);
    }

    @Test
    void findsNothingWhenNoAncestorHoldsTheScripts() {
        assertThat(RepositoryRoot.findFrom(tempDir)).isEmpty();
    }

    @Test
    void anchorsARelativeDefaultAtTheRoot() throws IOException {
        var root = checkout();
        var below = Files.createDirectories(root.resolve("client"));

        assertThat(RepositoryRoot.resolveFrom(below, "scripts/test-config.json"))
            .isEqualTo(root.resolve("scripts/test-config.json"));
    }

    @Test
    void leavesThePathRelativeWhenThereIsNoRootToAnchorItAt() {
        // Unchanged rather than guessed at: the working directory is still the best answer
        // available, and it is the one every previous run used.
        assertThat(RepositoryRoot.resolveFrom(tempDir, "scripts/test-config.json"))
            .isEqualTo(Path.of("scripts/test-config.json"));
    }

    @Test
    void findsTheCheckoutTheTestsThemselvesRunIn() {
        // Guards the marker: tests run from the client module, one level below the root.
        assertThat(RepositoryRoot.find()).hasValueSatisfying(
                root -> assertThat(root.resolve(RepositoryRoot.MARKER)).isDirectory());
    }

    @Test
    void readsTheJarOutOfTheUrlTheBootLoaderReports() {
        // Verbatim from a packaged run. Boot's own scheme, and a /! separator rather than the
        // !/ a jar: URL uses -- reading it as the latter left a run from outside the checkout
        // with no root at all.
        assertThat(RepositoryRoot
            .pathOf("jar:nested:/checkout/client/target/client-1.0.0.jar/!BOOT-INF/classes/!/"))
            .contains(Path.of("/checkout/client/target/client-1.0.0.jar"));
    }

    @Test
    void readsTheJarOutOfAPlainNestedJarUrl() {
        assertThat(RepositoryRoot.pathOf("jar:file:/checkout/client/target/client-1.0.0.jar!/BOOT-INF/classes/!/"))
            .contains(Path.of("/checkout/client/target/client-1.0.0.jar"));
    }

    @Test
    void readsTheDirectoryOutOfAPlainCodeSourceUrl() {
        assertThat(RepositoryRoot.pathOf("file:/checkout/client/target/classes/"))
            .contains(Path.of("/checkout/client/target/classes"));
    }

    @Test
    void readsNothingOutOfALocationThatIsNotOnDisk() {
        assertThat(RepositoryRoot.pathOf("http://example.com/classes/")).isEmpty();
    }

    private Path checkout() throws IOException {
        return checkout(tempDir.resolve("checkout"));
    }

    private Path checkout(Path root) throws IOException {
        Files.createDirectories(root.resolve(RepositoryRoot.MARKER));
        return root;
    }
}
