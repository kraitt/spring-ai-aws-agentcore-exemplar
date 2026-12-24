package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.check.ModeRunner;
import com.amazonaws.guidance.customersupport.testclient.config.RepositoryRoot;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * The configuration check: finds {@code test-config.json}, reads it, and reports which
 * required fields are absent or blank.
 *
 * <p>
 * Writing the file is what {@code --setup} does through {@link SetupConfigWriter}, and the
 * required-field list is {@link SetupConfig#missingFields()}. This mode exists to run that
 * list against a configuration that already exists: as part of {@code --setup} it runs only
 * after every CloudFormation stack has been queried, so without it there is no way to ask
 * whether a file is usable without going back to AWS to rebuild it.
 *
 * <p>
 * So this is the only mode that talks to nothing: no AWS call, no credentials, no region. It is
 * the cheapest thing to run when a check complains its configuration is short of something, and
 * the right first step after copying a configuration between machines.
 *
 * <p>
 * Selected with {@code --verify-config}. Without it this does nothing and another mode runs
 * instead; see {@link SupervisorTestClientApplication#VERIFY_CONFIG_OPTION}. It takes
 * {@code --test-config=} like every check, and unlike them it also searches the older location
 * when that argument is left off -- see {@link ConfigLocation}.
 */
@Component
public class ConfigVerificationRunner implements ModeRunner, ExitCodeGenerator {

    private final ApplicationArguments arguments;

    private final SetupConfigReader configReader;

    private final CheckReporter reporter;

    private int exitCode;

    public ConfigVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            CheckReporter reporter) {
        this.arguments = arguments;
        this.configReader = configReader;
        this.reporter = reporter;
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_CONFIG_OPTION;
    }

    @Override
    public void run(String... args) {
        if (!arguments.containsOption(option())) {
            return;
        }
        reporter.runStarting("Test: Configuration");

        var preferred = optional("test-config").map(Path::of)
            .orElseGet(() -> RepositoryRoot.resolve(SetupRunner.DEFAULT_OUTPUT));
        var found = ConfigLocation.find(preferred).orElse(null);
        if (found == null) {
            // Named rather than summarised: which paths were tried is the whole of what a
            // reader needs here.
            reporter.runUnavailable("Configuration file not found. Looked in:");
            ConfigLocation.searched(preferred).forEach(path -> reporter.line("  " + path));
            reporter.line("");
            reporter.line("Run setup first:");
            reporter.line("  java -jar client/target/client-1.0.0.jar --setup");
            this.exitCode = 1;
            return;
        }
        reporter.line("Configuration: " + found);

        SetupConfig config;
        try {
            config = configReader.read(found);
        }
        catch (Exception ex) {
            // Broad, as in every other mode: whatever went wrong, the reader needs it printed
            // where they are looking rather than under Boot's own failure analysis.
            reporter.runUnavailable(ex.getMessage() == null ? ex.toString() : ex.getMessage());
            this.exitCode = 1;
            return;
        }

        // The region is reported rather than required up front, unlike in
        // DeploymentCheckRunner: here a missing one is a field to list among the others, which
        // is what validate_config makes of it.
        reporter.line("Region: " + (config.awsRegion() == null ? "(not set)" : config.awsRegion()));
        reporter.line("");
        reporter.line("Checking required fields...");

        var missing = config.missingFields();
        if (missing.isEmpty()) {
            reporter.runPassed("PASSED: configuration has every required field");
        }
        else {
            reporter.runFailed("FAILED: configuration is missing %d required field%s".formatted(missing.size(),
                    missing.size() == 1 ? "" : "s"), missing);
        }
        this.exitCode = missing.isEmpty() ? 0 : 1;
    }

    /** @see DeploymentCheckRunner for the same argument, read the same way */
    private Optional<String> optional(String name) {
        var values = arguments.getOptionValues(name);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }
}
