package com.amazonaws.guidance.customersupport.testclient.config;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.FileSystemNotFoundException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Finds the repository root, so the defaults that are named relative to it resolve wherever the
 * jar is run from.
 *
 * <p>
 * Every default path here -- the test users file, {@code test-config.json}, the event logs -- is
 * written relative to the repository root, because those files are the single copy the scripts
 * and the harness share. Resolving them against the working directory instead meant the jar only
 * worked when launched from the root, and launching it from {@code client/}, where the jar
 * itself sits, failed with nothing but a path that looked correct. Anchoring them here keeps the
 * single-copy arrangement and drops the requirement to stand in a particular directory.
 *
 * <p>
 * Only defaults are anchored. A path given on the command line stays relative to the working
 * directory, since that is what someone typing one means by it.
 */
public final class RepositoryRoot {

    /**
     * What identifies the root: the directory every repository-root-relative default is named
     * against. Present in the checkout and in no module below it, so the first ancestor holding
     * one is the root.
     */
    static final String MARKER = "scripts";

    private static final String JAR_SCHEME = "jar:";

    private static final String NESTED_SCHEME = "nested:";

    private RepositoryRoot() {
    }

    /**
     * @return the root of the checkout this run belongs to, looked for above the working
     * directory first and above the running code second, so that a run from outside the checkout
     * still finds it. Empty when neither has one above it
     */
    public static Optional<Path> find() {
        return findFrom(Path.of("")).or(() -> codeSource().flatMap(RepositoryRoot::findFrom));
    }

    /**
     * @param relative a path relative to the repository root
     * @return that path anchored at the root, or unchanged when no root was found -- the working
     * directory is then still the best answer available, and the one every previous run used
     */
    public static Path resolve(String relative) {
        return find().map(root -> root.resolve(relative)).orElseGet(() -> Path.of(relative));
    }

    /**
     * @param start where to begin the walk; a file rather than a directory is fine, the walk
     * steps up out of it
     * @param relative a path relative to the repository root
     * @return the anchored path, or unchanged when no ancestor of {@code start} is a root
     */
    static Path resolveFrom(Path start, String relative) {
        return findFrom(start).map(root -> root.resolve(relative)).orElseGet(() -> Path.of(relative));
    }

    /**
     * @param start where to begin the walk
     * @return the nearest ancestor of {@code start}, itself included, that holds the marker
     * directory; empty when none does. Nearest rather than furthest, so a checkout vendored
     * inside another resolves against its own files
     */
    static Optional<Path> findFrom(Path start) {
        for (var candidate = start.toAbsolutePath(); candidate != null; candidate = candidate.getParent()) {
            if (Files.isDirectory(candidate.resolve(MARKER))) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    /**
     * @return the jar or class directory this class was loaded from, empty when the location is
     * not one on disk. Not worth reporting when it is: this is only ever the fallback, and the
     * working directory has already been tried
     */
    private static Optional<Path> codeSource() {
        var source = RepositoryRoot.class.getProtectionDomain().getCodeSource();
        return source == null || source.getLocation() == null ? Optional.empty()
                : pathOf(source.getLocation().toString());
    }

    /**
     * @param location a code source URL
     * @return the file on disk it names, empty when it names none. Whichever form it takes, what
     * comes back is the jar or the class directory, and the walk wants the same thing of both
     */
    static Optional<Path> pathOf(String location) {
        var remaining = location.startsWith(JAR_SCHEME) ? location.substring(JAR_SCHEME.length()) : location;
        try {
            // Boot packages the classes inside the jar and addresses them with its own scheme:
            // jar:nested:/checkout/client/target/app.jar/!BOOT-INF/classes/!/. The path in front
            // of the separator is a plain one rather than a URI, and the separator is /! rather
            // than the !/ a jar: URL uses -- reading it as the latter is what left a run from
            // outside the checkout falling back to the working directory.
            if (remaining.startsWith(NESTED_SCHEME)) {
                return Optional.of(Path.of(upTo(remaining.substring(NESTED_SCHEME.length()), "/!")));
            }
            var file = upTo(remaining, "!/");
            return file.startsWith("file:") ? Optional.of(Path.of(new URI(file))) : Optional.empty();
        }
        catch (URISyntaxException | IllegalArgumentException | FileSystemNotFoundException ex) {
            return Optional.empty();
        }
    }

    private static String upTo(String value, String separator) {
        var index = value.indexOf(separator);
        return index < 0 ? value : value.substring(0, index);
    }
}
