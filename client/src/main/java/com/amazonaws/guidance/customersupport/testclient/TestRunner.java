package com.amazonaws.guidance.customersupport.testclient;

import com.amazonaws.guidance.customersupport.testclient.auth.CognitoAuthenticator;
import com.amazonaws.guidance.customersupport.testclient.config.RepositoryRoot;
import com.amazonaws.guidance.customersupport.testclient.config.TestConfigLoader;
import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig;
import com.amazonaws.guidance.customersupport.testclient.invoke.AgentInvoker;
import com.amazonaws.guidance.customersupport.testclient.invoke.InvocationEventListener;
import com.amazonaws.guidance.customersupport.testclient.invoke.InvocationEventParser;
import com.amazonaws.guidance.customersupport.testclient.report.ConsoleReporter;
import com.amazonaws.guidance.customersupport.testclient.report.EventLogWriter;
import com.amazonaws.guidance.customersupport.testclient.report.ScreenshotWriter;
import com.amazonaws.guidance.customersupport.testclient.report.TestOutcome;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The harness itself: reads the command line, runs every selected scenario against every
 * selected customer, and reports.
 *
 * <p>
 * Arguments use Spring's {@code --key=value} form rather than a space-separated one, so
 * {@link ApplicationArguments} can parse them directly.
 */
@Component
public class TestRunner implements CommandLineRunner, ExitCodeGenerator {

    /** The pause between invocations, which is what keeps a full run under the throttles. */
    private static final int THROTTLE_PAUSE_SECONDS = 1;

    /**
     * Where event logs and screenshots go by default, relative to the repository root, so that
     * a run from anywhere in the checkout adds to the one collection rather than starting a new
     * one beside wherever it was launched.
     */
    static final String DEFAULT_LOG_DIR = "logs";

    private final ApplicationArguments arguments;

    private final TestConfigLoader configLoader;

    private final ConsoleReporter reporter;

    private final InvocationEventParser parser;

    private final RestClient restClient;

    private int exitCode;

    public TestRunner(ApplicationArguments arguments, TestConfigLoader configLoader, ConsoleReporter reporter,
            InvocationEventParser parser, RestClient restClient) {
        this.arguments = arguments;
        this.configLoader = configLoader;
        this.reporter = reporter;
        this.parser = parser;
        this.restClient = restClient;
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    @Override
    public void run(String... args) {
        if (!SupervisorTestClientApplication.scenariosSelected(arguments)) {
            // --setup and --verify-cognito select the other runners instead; running
            // scenarios then would fail anyway, since those modes are what produce and check
            // the configuration the scenarios need.
            return;
        }
        var region = SupervisorTestClientApplication.defaultRegion();
        var configLocation = optional("config").orElseGet(() -> TestConfigLoader.defaultConfigLocation(region));
        var logDir = optional("log-dir").map(Path::of).orElseGet(() -> RepositoryRoot.resolve(DEFAULT_LOG_DIR));

        var config = configLoader.load(configLocation);
        var scenarios = selectScenarios(arguments);
        var customers = selectCustomers(arguments, config.users());

        reporter.runStarting(scenarios.size(), customers.size());

        var invoker = new AgentInvoker(restClient, parser, config.region());
        var outcomes = new ArrayList<TestOutcome>();

        try (var authenticator = CognitoAuthenticator.forConfig(config)) {
            var executed = 0;
            for (TestUsersConfig.TestUser customer : customers) {
                reporter.customerStarting(customer.customerId());
                for (AgentScenario scenario : scenarios) {
                    if (executed > 0) {
                        reporter.throttlePause(THROTTLE_PAUSE_SECONDS);
                        pause();
                    }
                    outcomes.add(runScenario(authenticator, invoker, config, customer, scenario, logDir));
                    executed++;
                }
            }
        }

        reporter.renderSummary(outcomes);
        this.exitCode = exitCodeFor(outcomes);
    }

    /**
     * Runs one scenario for one customer.
     * <p>
     * Every failure is caught and turned into a failed outcome rather than propagated:
     * aborting the whole run when one login fails would throw away the results of every
     * scenario that would have followed.
     */
    private TestOutcome runScenario(CognitoAuthenticator authenticator, AgentInvoker invoker, TestUsersConfig config,
            TestUsersConfig.TestUser customer, AgentScenario scenario, Path logDir) {
        var sessionId = "test-%s-%s".formatted(scenario.key(), UUID.randomUUID());
        reporter.scenarioStarting(scenario, sessionId);
        reporter.authenticating(customer.email());

        // Screenshots go beside the event log rather than into it: the log is one line per
        // frame, and a base64 PNG on one of those lines helps nobody.
        var screenshotWriter = new ScreenshotWriter(logDir);

        try (var logWriter = EventLogWriter.open(logDir, scenario.prompt())) {
            var token = authenticator.authenticate(config.clientId(), customer.email(), customer.password());
            var result = invoker.invoke(config.runtimeArn(), token, sessionId, scenario.prompt(),
                    InvocationEventListener.composite(reporter, logWriter, screenshotWriter));
            reporter.logWritten(logWriter.logFile());
            reporter.screenshotsWritten(screenshotWriter.written(), screenshotWriter.failures());

            // A response at all is the pass condition. Which sub-agent answered is not checked
            // here: the supervisor returns no tool metadata, so the check could only ever warn,
            // and it warned on every run. ./scripts/check-supervisor-delegation.sh is what
            // establishes the handover, from the logs rather than from the response.
            return new TestOutcome(customer.customerId(), scenario, true);
        }
        catch (Exception ex) {
            reporter.invocationFailed("%s failed: %s".formatted(scenario.displayName(), ex.getMessage()));
            return new TestOutcome(customer.customerId(), scenario, false);
        }
    }

    private static void pause() {
        try {
            Thread.sleep(Duration.ofSeconds(THROTTLE_PAUSE_SECONDS));
        }
        catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        }
    }

    private Optional<String> optional(String name) {
        var values = arguments.getOptionValues(name);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    /**
     * @param args the parsed command line
     * @return the scenarios {@code --agent=} selected, every scenario by default
     * @throws IllegalArgumentException when the value names no scenario
     */
    static List<AgentScenario> selectScenarios(ApplicationArguments args) {
        var values = args.getOptionValues("agent");
        if (values == null || values.isEmpty() || "all".equals(values.getFirst())) {
            return Arrays.asList(AgentScenario.values());
        }
        return List.of(AgentScenario.fromKey(values.getFirst()));
    }

    /**
     * @param args the parsed command line
     * @param users every configured test user
     * @return the users {@code --customer=} selected, the first by default
     * @throws IllegalArgumentException when an index is unparseable or out of range
     */
    static List<TestUsersConfig.TestUser> selectCustomers(ApplicationArguments args,
            List<TestUsersConfig.TestUser> users) {
        var values = args.getOptionValues("customer");
        if (values == null || values.isEmpty()) {
            return List.of(users.getFirst());
        }
        var value = values.getFirst();
        if ("all".equalsIgnoreCase(value)) {
            return users;
        }
        var selected = new ArrayList<TestUsersConfig.TestUser>();
        for (String part : value.split(",")) {
            var trimmed = part.strip();
            int index;
            try {
                index = Integer.parseInt(trimmed);
            }
            catch (NumberFormatException ex) {
                throw new IllegalArgumentException(
                        "Invalid customer argument '%s'. Use an index (0), a list (0,2,5), or 'all'".formatted(trimmed),
                        ex);
            }
            if (index < 0 || index >= users.size()) {
                throw new IllegalArgumentException(
                        "Customer index %d out of range (0-%d)".formatted(index, users.size() - 1));
            }
            selected.add(users.get(index));
        }
        return selected;
    }

    /**
     * @param outcomes every scenario that ran
     * @return 0 when all passed and at least one ran, else 1
     */
    static int exitCodeFor(List<TestOutcome> outcomes) {
        return !outcomes.isEmpty() && outcomes.stream().allMatch(TestOutcome::passed) ? 0 : 1;
    }
}
