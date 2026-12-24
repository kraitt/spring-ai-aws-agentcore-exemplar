package com.amazonaws.guidance.customersupport.testclient.check;

import com.amazonaws.guidance.customersupport.testclient.config.RepositoryRoot;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ExitCodeGenerator;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

/**
 * What every {@code tests/integration/01_infrastructure} check does around its own checking:
 * stand aside unless its flag was given, read the configuration the setup mode harvested,
 * check in the region that configuration records, and turn the issues found into a verdict and
 * an exit code.
 *
 * <p>
 * Options every check accepts: {@code --test-config=} for the harvested configuration to read,
 * and {@code --profile=} for named credentials. The region is never an option: it is the one
 * the configuration records -- checking resources in a region other than the one they were
 * harvested from would be checking a different deployment.
 */
public abstract class DeploymentCheckRunner implements ModeRunner, ExitCodeGenerator {

    private final ApplicationArguments arguments;

    private final SetupConfigReader configReader;

    private final CheckReporter reporter;

    private int exitCode;

    protected DeploymentCheckRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            CheckReporter reporter) {
        this.arguments = arguments;
        this.configReader = configReader;
        this.reporter = reporter;
    }

    /** @return the option that selects this check, without its leading dashes */
    @Override
    public abstract String option();

    /**
     * @return the parsed command line, for a check that takes an option of its own beyond the
     * {@code --test-config} and {@code --profile} every one of them accepts
     */
    protected final ApplicationArguments arguments() {
        return arguments;
    }

    /** @return the banner, such as {@code Test: Gateways Validation} */
    protected abstract String title();

    /** @return what the check is about to do, such as {@code Checking Gateways...} */
    protected abstract String subject();

    /** @return the message for a run that found no issues */
    protected abstract String passedMessage();

    /** @return the message for a run that found some */
    protected abstract String failedMessage();

    /**
     * Does the checking itself.
     * @param region the region the configuration records
     * @param profile the named credentials profile, null for the default chain
     * @param config the harvested configuration
     * @return the issues found, empty when everything checked out
     */
    protected abstract List<String> check(String region, String profile, SetupConfig config);

    @Override
    public final int getExitCode() {
        return exitCode;
    }

    @Override
    public final void run(String... args) {
        if (!arguments.containsOption(option())) {
            return;
        }
        var location = optional("test-config").map(Path::of)
            .orElseGet(() -> RepositoryRoot.resolve(SetupRunner.DEFAULT_OUTPUT));

        reporter.runStarting(title());
        try {
            var config = configReader.read(location);
            if (config.awsRegion() == null) {
                // Naming the file is what tells the reader which one to regenerate.
                reporter.runUnavailable("%s does not name aws_region".formatted(location));
                this.exitCode = 1;
                return;
            }
            reporter.checkStarting(config.awsRegion(), subject());

            var issues = check(config.awsRegion(), optional("profile").orElse(null), config);
            if (issues.isEmpty()) {
                reporter.runPassed(passedMessage());
            }
            else {
                reporter.runFailed(failedMessage(), issues);
            }
            this.exitCode = issues.isEmpty() ? 0 : 1;
        }
        catch (Exception ex) {
            // Deliberately broad: whatever went wrong, the reader needs it printed where they
            // are looking rather than as a stack trace buried under Boot's own failure
            // analysis.
            reporter.runUnavailable(ex.getMessage() == null ? ex.toString() : ex.getMessage());
            this.exitCode = 1;
        }
    }

    private Optional<String> optional(String name) {
        var values = arguments.getOptionValues(name);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }
}
