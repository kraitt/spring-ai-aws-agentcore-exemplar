package com.amazonaws.guidance.customersupport.testclient.describe;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * Prints what AWS says about each deployed resource.
 *
 * <p>
 * Unlike the reporters the checks use, nothing here is a tick or a cross: this mode reports
 * what is there and leaves the reader to decide whether it is what they expected. A status this
 * harness has never heard of prints the same way as {@code ACTIVE}.
 */
@Component
public class ResourceDescriptionReporter {

    private static final String THIN_RULE = "-".repeat(60);

    private final CheckReporter reporter;

    public ResourceDescriptionReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    /** @param heading the group of resources about to be described */
    public void sectionStarting(String heading) {
        reporter.line("");
        reporter.line(heading);
        reporter.line(THIN_RULE);
    }

    /**
     * @param stackName the stack described
     * @param status its status, null when no stack has that name
     */
    public void stack(String stackName, String status) {
        reporter.line("%s: %s".formatted(stackName, status == null ? "not found" : status));
    }

    /**
     * @param outputs every output the stack publishes, keyed by name
     * @param known the output names this harness harvests, so the rest can be marked as ones
     * it ignores -- which is the whole reason to print them
     */
    public void stackOutputs(Map<String, String> outputs, List<String> known) {
        if (outputs.isEmpty()) {
            reporter.line("  (no outputs)");
            return;
        }
        outputs.forEach((key, value) -> reporter.line("  %s%s = %s".formatted(key, known.contains(key) ? "" : " *",
                value)));
    }

    /**
     * @param label how the harness names this resource
     * @param identifier what it was looked up by
     * @param status its status, null when nothing has that identifier
     */
    public void resource(String label, String identifier, String status) {
        reporter.line("%s (%s): %s".formatted(label, identifier, status == null ? "not found" : status));
    }

    /** @param targets the gateway's target names, empty when it carries none */
    public void targets(List<String> targets) {
        reporter.line("  targets: " + (targets.isEmpty() ? "(none)" : String.join(", ", targets)));
    }

    /** @param label the resource the configuration does not name */
    public void notConfigured(String label) {
        reporter.line("%s: not in configuration".formatted(label));
    }

    /**
     * @param label the resource that could not be described
     * @param message why not
     */
    public void unreadable(String label, String message) {
        reporter.line("%s: could not be described -- %s".formatted(label, message));
    }

    /** Explains the marker {@link #stackOutputs} puts against outputs the harness ignores. */
    public void legend() {
        reporter.line("");
        reporter.line("* output is published by the stack but not harvested by --setup");
    }
}
