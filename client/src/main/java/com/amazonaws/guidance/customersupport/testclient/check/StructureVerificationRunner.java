package com.amazonaws.guidance.customersupport.testclient.check;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import org.springframework.boot.ApplicationArguments;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.context.ApplicationContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Supplier;

/**
 * The structure check: holds the harness up against itself and reports anything that does not
 * line up.
 *
 * <p>
 * A renamed method or a missing class cannot survive {@code mvn compile}, so nothing here needs
 * to check that the pieces exist. What the compiler cannot see is whether they are wired to
 * each other the way they are supposed to be, and that is what this checks.
 *
 * <p>
 * Every mode has to be declared twice: as a {@link ModeRunner} bean that claims a flag, and in
 * {@code MODE_OPTIONS} so the scenario harness stands aside for it. Nothing makes the two agree,
 * and each way of disagreeing fails quietly:
 *
 * <ul>
 * <li>A mode whose flag is not registered runs <em>alongside</em> the scenario harness rather
 * than instead of it, so the jar does two things at once and reports the wrong exit code.</li>
 * <li>A registered flag no mode claims silences every mode -- including the scenario harness,
 * which stands aside for it -- so the jar does nothing at all and exits 0.</li>
 * <li>Two modes claiming one flag both run.</li>
 * </ul>
 *
 * <p>
 * Selected with {@code --verify-structure}. Like {@code --verify-config} it talks to nothing:
 * no AWS, no credentials, not even the harvested configuration. It reads only what the
 * container built, so it answers on any machine that can run the jar.
 */
@Component
public class StructureVerificationRunner implements ModeRunner, ExitCodeGenerator {

    private final ApplicationArguments arguments;

    private final Supplier<List<ModeRunner>> modes;

    private final CheckReporter reporter;

    /**
     * Wired by Spring, asking the container for the modes rather than having them injected.
     * <p>
     * A {@code List<ModeRunner>} parameter would look like the obvious way to do this and is
     * wrong: Spring leaves a bean out of a collection injected into itself, so this mode --
     * which is one of them -- would be missing from its own inventory and would report its own
     * flag as claimed by nobody. Asking the context includes it. The lookup is deferred behind
     * a supplier so it happens when the check runs, by which time every singleton exists.
     */
    @Autowired
    public StructureVerificationRunner(ApplicationArguments arguments, ApplicationContext context,
            CheckReporter reporter) {
        this(arguments, () -> List.copyOf(context.getBeansOfType(ModeRunner.class).values()), reporter);
    }

    StructureVerificationRunner(ApplicationArguments arguments, Supplier<List<ModeRunner>> modes,
            CheckReporter reporter) {
        this.arguments = arguments;
        this.modes = modes;
        this.reporter = reporter;
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    private int exitCode;

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_STRUCTURE_OPTION;
    }

    @Override
    public void run(String... args) {
        if (!arguments.containsOption(option())) {
            return;
        }
        reporter.runStarting("Test: Harness Structure");

        var registered = SupervisorTestClientApplication.modeOptions();

        // Built as a map so a flag two modes claim is visible as a list rather than as a
        // silently dropped duplicate.
        var built = modes.get();
        var claimants = new LinkedHashMap<String, List<String>>();
        built.forEach(mode -> claimants.computeIfAbsent(mode.option(), option -> new ArrayList<>())
            .add(mode.getClass().getSimpleName()));

        reporter.line("Modes the container built: " + built.size());
        reporter.line("Flags registered in MODE_OPTIONS: " + registered.size());
        reporter.line("");
        reporter.line("Checking every mode is registered and every flag is claimed...");
        reporter.line("-".repeat(60));

        var issues = new ArrayList<String>();
        claimants.forEach((option, claimedBy) -> {
            var ok = registered.contains(option) && claimedBy.size() == 1;
            reporter.line("  %s --%s -> %s".formatted(ok ? "✓" : "✗", option, String.join(", ", claimedBy)));
            if (!registered.contains(option)) {
                issues.add("--%s is claimed by %s but is not registered in MODE_OPTIONS, so it runs alongside "
                    .formatted(option, String.join(", ", claimedBy)) + "the scenario harness rather than instead of it");
            }
            if (claimedBy.size() > 1) {
                issues.add("--%s is claimed by more than one mode: %s".formatted(option, String.join(", ", claimedBy)));
            }
        });

        registered.stream().filter(option -> !claimants.containsKey(option)).forEach(option -> {
            reporter.line("  ✗ --%s -> (no mode claims it)".formatted(option));
            issues.add("--%s is registered in MODE_OPTIONS but no mode claims it, so giving it silences every mode"
                .formatted(option));
        });

        if (issues.isEmpty()) {
            reporter.runPassed("PASSED: every mode is registered and every flag is claimed");
        }
        else {
            reporter.runFailed("FAILED: harness structure issues found", issues);
        }
        this.exitCode = issues.isEmpty() ? 0 : 1;
    }
}
