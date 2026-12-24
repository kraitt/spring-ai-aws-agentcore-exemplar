package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.check.ModeRunner;
import com.amazonaws.guidance.customersupport.testclient.config.ConfigNotFoundException;
import com.amazonaws.guidance.customersupport.testclient.config.RepositoryRoot;
import com.amazonaws.guidance.customersupport.testclient.config.TestConfigLoader;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Optional;

/**
 * The setup mode: harvests the deployed stacks' outputs, pins the test user the checks sign in
 * as, and writes {@code test-config.json}.
 *
 * <p>
 * Selected with {@code --setup}. Without it this does nothing and the scenario harness runs
 * instead, so one jar covers both steps; see
 * {@link SupervisorTestClientApplication#SETUP_OPTION}.
 *
 * <p>
 * Options: {@code --region=} (else {@code AWS_REGION}), {@code --profile=} for named
 * credentials, {@code --config=} for the test users file, and {@code --output=} for where the
 * configuration is written.
 */
@Component
public class SetupRunner implements ModeRunner, ExitCodeGenerator {

    /** Where the checks that read this file back look for it. */
    public static final String DEFAULT_OUTPUT = "scripts/test-config.json";

    private final ApplicationArguments arguments;

    private final StackOutputCollector collector;

    private final TestConfigLoader configLoader;

    private final SetupConfigWriter configWriter;

    private final SetupReporter reporter;

    private int exitCode;

    public SetupRunner(ApplicationArguments arguments, StackOutputCollector collector, TestConfigLoader configLoader,
            SetupConfigWriter configWriter, SetupReporter reporter) {
        this.arguments = arguments;
        this.collector = collector;
        this.configLoader = configLoader;
        this.configWriter = configWriter;
        this.reporter = reporter;
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.SETUP_OPTION;
    }

    @Override
    public void run(String... args) {
        if (!arguments.containsOption(option())) {
            return;
        }
        var region = optional("region").orElseGet(SupervisorTestClientApplication::defaultRegion);
        var destination = optional("output").map(Path::of).orElseGet(() -> RepositoryRoot.resolve(DEFAULT_OUTPUT));

        reporter.runStarting(region);
        try (var source = CloudFormationStackOutputs.forRegion(region, optional("profile").orElse(null))) {
            this.exitCode = setUp(source, region, destination);
        }
        catch (Exception ex) {
            // Deliberately broad: whatever went wrong, the reader needs it printed where they
            // are looking rather than as a stack trace buried under Boot's own failure
            // analysis.
            reporter.runFailed(ex.getMessage() == null ? ex.toString() : ex.getMessage());
            this.exitCode = 1;
        }
    }

    /**
     * @param source the stack reader to collect through
     * @param region the region being set up
     * @param destination where to write the configuration
     * @return 0 when a complete configuration was written, 1 when required fields are missing
     * @throws SetupException when the configuration cannot be written
     */
    int setUp(StackOutputSource source, String region, Path destination) {
        var config = resolveTestUser(collector.collect(source, region), region);

        // Validated before anything is written: a partial test-config.json read by a later
        // step is worse than none at all.
        var missing = config.missingFields();
        if (!missing.isEmpty()) {
            reporter.configurationIncomplete(missing);
            return 1;
        }

        var written = configWriter.write(config, destination);
        reporter.renderSummary(config);
        reporter.runSucceeded(written);
        return 0;
    }

    /**
     * Adds the user the checks authenticate as -- the first in the file
     * {@code --setup-test-users} writes.
     * <p>
     * A missing or empty file is reported but not thrown: validation names {@code test_user}
     * among the missing fields straight after, which tells the reader what is wrong in the
     * same place as everything else that is.
     * @param config the configuration collected so far
     * @param region the region, which names the default test users file
     * @return the configuration, with a test user when one could be resolved
     */
    private SetupConfig resolveTestUser(SetupConfig config, String region) {
        if (config.value(StackOutput.COGNITO_USER_POOL).isEmpty()) {
            reporter.testUserLookupSkipped();
            return config;
        }
        var location = optional("config").orElseGet(() -> TestConfigLoader.defaultConfigLocation(region));
        reporter.testUserLookupStarting(location);
        try {
            var users = configLoader.load(location).users();
            if (users == null || users.isEmpty()) {
                reporter.testUserUnavailable("%s lists no users".formatted(location));
                return config;
            }
            var user = users.getFirst();
            reporter.testUserSelected(user);
            return config.withTestUser(user);
        }
        catch (ConfigNotFoundException ex) {
            reporter.testUserUnavailable(ex.getMessage());
            return config;
        }
    }

    private Optional<String> optional(String name) {
        var values = arguments.getOptionValues(name);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }
}
