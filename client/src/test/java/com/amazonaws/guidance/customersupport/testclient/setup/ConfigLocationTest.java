package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.RepositoryRoot;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class ConfigLocationTest {

    @TempDir
    private Path tempDir;

    @Test
    void searchesTheOlderLocationOnlyWhenTheCallerTookTheDefault() {
        // The anchored default, which is what the callers pass when nobody named a path.
        var searched = ConfigLocation.searched(RepositoryRoot.resolve(SetupRunner.DEFAULT_OUTPUT));

        assertThat(searched).containsExactly(RepositoryRoot.resolve(SetupRunner.DEFAULT_OUTPUT),
                RepositoryRoot.resolve(ConfigLocation.LEGACY_LOCATION));
    }

    @Test
    void searchesBothPathsUnderTheRepositoryRootRatherThanTheWorkingDirectory() {
        var root = RepositoryRoot.find().orElseThrow();

        assertThat(ConfigLocation.searched(RepositoryRoot.resolve(SetupRunner.DEFAULT_OUTPUT)))
                .containsExactly(root.resolve(SetupRunner.DEFAULT_OUTPUT), root.resolve(ConfigLocation.LEGACY_LOCATION));
    }

    @Test
    void searchesOnlyWhatWasNamedWhenOneWasNamed() {
        // A path given explicitly is a statement about which file is wanted; quietly reading a
        // different one would be the opposite of helpful.
        var named = Path.of("/somewhere/else/test-config.json");

        assertThat(ConfigLocation.searched(named)).containsExactly(named);
    }

    @Test
    void findsNothingWhenNeitherPathHoldsAFile() {
        assertThat(ConfigLocation.find(tempDir.resolve("absent.json"))).isEmpty();
    }

    @Test
    void findsTheFileThatIsThere() throws IOException {
        var present = Files.writeString(tempDir.resolve("test-config.json"), "{}");

        assertThat(ConfigLocation.find(present)).contains(present);
    }

    @Test
    void findsNothingWhenThePathIsADirectory() {
        // isRegularFile, not exists: a directory named test-config.json is not a file to read.
        assertThat(ConfigLocation.find(tempDir)).isEmpty();
    }
}
