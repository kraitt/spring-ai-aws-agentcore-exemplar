package com.amazonaws.guidance.customersupport.testclient.check;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class StructureVerificationRunnerTest {

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @param option the flag this stand-in mode claims */
    private static ModeRunner mode(String option) {
        return new ModeRunner() {
            @Override
            public String option() {
                return option;
            }

            @Override
            public void run(String... args) {
            }
        };
    }

    private StructureVerificationRunner runner(List<String> args, List<ModeRunner> modes) {
        return new StructureVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                () -> modes, frame);
    }

    private StructureVerificationRunner check(List<ModeRunner> modes) {
        var args = List.of("--verify-structure");
        var runner = runner(args, modes);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    /** @return one stand-in mode per registered flag, which is a harness that lines up */
    private static List<ModeRunner> everyRegisteredMode() {
        return SupervisorTestClientApplication.modeOptions().stream().map(StructureVerificationRunnerTest::mode)
                .toList();
    }

    @Test
    void doesNothingWithoutTheVerifyStructureFlag() {
        var args = List.of("--verify-config");
        var runner = runner(args, everyRegisteredMode());

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void passesAHarnessWhereEveryFlagLinesUp() {
        var runner = check(everyRegisteredMode());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Harness Structure")
            .contains("PASSED: every mode is registered and every flag is claimed");
    }

    @Test
    void passesTheHarnessAsItIsActuallyWired() {
        // The assertion the whole mode exists for, run against the real MODE_OPTIONS: adding a
        // flag to one place and not the other should fail here rather than in a confused run.
        var runner = check(everyRegisteredMode());

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void failsWhenAModesFlagWasNeverRegistered() {
        // The quiet failure this is really for: the mode runs alongside the scenario harness
        // rather than instead of it.
        var modes = new java.util.ArrayList<>(everyRegisteredMode());
        modes.add(mode("verify-something-new"));

        var runner = check(modes);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("✗ --verify-something-new")
            .contains("is not registered in MODE_OPTIONS")
            .contains("runs alongside the scenario harness rather than instead of it");
    }

    @Test
    void failsWhenARegisteredFlagIsClaimedByNoMode() {
        // The other way round, and worse: the flag silences every mode, so the jar does
        // nothing and exits 0.
        var modes = everyRegisteredMode().stream()
            .filter(runner -> !runner.option().equals(SupervisorTestClientApplication.VERIFY_CONFIG_OPTION))
            .toList();

        var runner = check(modes);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("✗ --verify-config -> (no mode claims it)")
            .contains("no mode claims it, so giving it silences every mode");
    }

    @Test
    void failsWhenTwoModesClaimOneFlag() {
        var modes = new java.util.ArrayList<>(everyRegisteredMode());
        modes.add(mode(SupervisorTestClientApplication.VERIFY_CONFIG_OPTION));

        var runner = check(modes);

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("is claimed by more than one mode");
    }

    @Test
    void countsWhatItFound() {
        var runner = check(everyRegisteredMode());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output())
            .contains("Modes the container built: " + SupervisorTestClientApplication.modeOptions().size())
            .contains("Flags registered in MODE_OPTIONS: " + SupervisorTestClientApplication.modeOptions().size());
    }

    @Test
    void talksToNothing() {
        // No configuration, no region, no credentials: it reads only what the container built,
        // so it answers on any machine that can run the jar.
        var runner = check(everyRegisteredMode());

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void registersItsOwnFlagAmongTheModes() {
        // Its own flag has to be in MODE_OPTIONS like any other, or running it would leave the
        // scenario harness running too.
        assertThat(SupervisorTestClientApplication.modeOptions())
            .contains(SupervisorTestClientApplication.VERIFY_STRUCTURE_OPTION);
    }
}
