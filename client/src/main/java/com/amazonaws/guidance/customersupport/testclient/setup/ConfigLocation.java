package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.RepositoryRoot;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * Finds {@code test-config.json}: where the setup step writes it, and failing that where an
 * older layout kept it.
 *
 * <p>
 * Every check takes {@code --test-config=} and defaults to {@link SetupRunner#DEFAULT_OUTPUT},
 * a single path. The fallback matters because a deployment validated before the files moved
 * still has its configuration in the old place, and reading it there is the difference between
 * a check running and a check reporting that setup was never run. When neither path holds a
 * file, both are named.
 */
public final class ConfigLocation {

    /** Where an older layout kept the file, relative to the repository root. */
    public static final String LEGACY_LOCATION = "deployment_validation/test-config.json";

    private ConfigLocation() {
    }

    /**
     * @param preferred where to look first: what {@code --test-config} named, or the default
     * @return the first of the searched paths that is a readable file, empty when none is
     */
    public static Optional<Path> find(Path preferred) {
        return searched(preferred).stream().filter(Files::isRegularFile).findFirst();
    }

    /**
     * @param preferred where to look first
     * @return every path {@link #find} considers, in order. Reported when none of them holds a
     * file, since "not found" is only useful alongside where it was looked for
     */
    public static List<Path> searched(Path preferred) {
        // Compared against the anchored default rather than the bare constant, because that is
        // what the callers pass when nobody named a path; comparing against the constant would
        // read every anchored default as an explicit choice and drop the fallback.
        if (!preferred.equals(RepositoryRoot.resolve(SetupRunner.DEFAULT_OUTPUT))) {
            // A path given explicitly is a statement about which file is wanted, and quietly
            // reading a different one would be the opposite of helpful.
            return List.of(preferred);
        }
        return List.of(preferred, RepositoryRoot.resolve(LEGACY_LOCATION));
    }
}
