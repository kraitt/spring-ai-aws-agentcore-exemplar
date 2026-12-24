package com.amazonaws.guidance.customersupport.testclient.users;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.auth.AuthenticationException;
import com.amazonaws.guidance.customersupport.testclient.check.ModeRunner;
import com.amazonaws.guidance.customersupport.testclient.config.RepositoryRoot;
import com.amazonaws.guidance.customersupport.testclient.config.TestConfigLoader;
import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.CloudFormationStackOutputs;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutputSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ExitCodeGenerator;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The test user setup mode: puts the roster of test customers in the deployed user pool and
 * writes the credentials file every other mode signs in with.
 *
 * <p>
 * Selected with {@code --setup-test-users}. Without it this does nothing and another mode runs
 * instead; see {@link SupervisorTestClientApplication#SETUP_TEST_USERS_OPTION}. It is separate
 * from {@code --setup}, which harvests the deployed stacks into
 * {@code scripts/test-config.json} and creates nothing -- and which reads the file
 * this writes to pin the user the integration tests authenticate as. The order between them is
 * therefore this one first.
 *
 * <p>
 * Options: {@code --password=} for the password every customer is left with, required unless
 * {@code --config-only} is given; {@code --config-only} to rewrite the file from the current
 * stack outputs without touching the pool; {@code --region=} (else {@code AWS_REGION});
 * {@code --profile=} for named credentials; {@code --output=} for where the file is written; and
 * {@code --config=} for the file {@code --config-only} keeps its users from, which is the one
 * being written unless this says otherwise.
 *
 * <p>
 * <strong>This mode writes to the deployed user pool.</strong> Every {@code --verify-*} flag
 * only reads; this one creates users and resets passwords, which is the whole point of the
 * script it replaces, but it is worth knowing before running it against anything shared. It
 * needs {@code cognito-idp:AdminGetUser}, {@code AdminCreateUser} and {@code AdminSetUserPassword}
 * on the pool, plus {@code cloudformation:DescribeStacks}.
 */
@Component
public class TestUsersSetupRunner implements ModeRunner, ExitCodeGenerator {

    /**
     * Rewrites the configuration from the current stack outputs, keeping the users already in
     * it and touching no user pool.
     * <p>
     * What it is for: a redeployed stack publishes a new runtime ARN and, if the pool was
     * replaced, new Cognito ids, while the users themselves are unchanged. This refreshes those
     * without needing the password again -- which is the only thing the file holds that AWS
     * cannot be asked for.
     */
    public static final String CONFIG_ONLY_OPTION = "config-only";

    /**
     * Where the file is written by default, given the region. This is the one copy the other
     * modes read, so writing here publishes it; no rebuild is involved. Named relative to the
     * repository root and anchored there by {@link RepositoryRoot}, as
     * {@link com.amazonaws.guidance.customersupport.testclient.config.TestConfigLoader#defaultConfigLocation}
     * is on the reading side, so both ends agree on the file wherever the jar is run from.
     */
    public static final String DEFAULT_OUTPUT = "scripts/test-users-config-%s.json";

    /** The outputs this mode needs, all published by the one stack that holds Cognito. */
    private static final List<StackOutput> REQUIRED = List.of(StackOutput.COGNITO_USER_POOL,
            StackOutput.COGNITO_CLIENT, StackOutput.SUPERVISOR_RUNTIME);

    private final ApplicationArguments arguments;

    private final TestConfigLoader configLoader;

    private final TestUsersConfigWriter configWriter;

    private final TestUsersReporter reporter;

    private final CustomerAdministrationFactory administrators;

    private int exitCode;

    /**
     * Wired by Spring, administering the pool through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell which
     * to use; tests take the other and supply an administrator that needs no credentials.
     */
    @Autowired
    public TestUsersSetupRunner(ApplicationArguments arguments, TestConfigLoader configLoader,
            TestUsersConfigWriter configWriter, TestUsersReporter reporter) {
        this(arguments, configLoader, configWriter, reporter, CognitoCustomerAdministrator::forRegion);
    }

    TestUsersSetupRunner(ApplicationArguments arguments, TestConfigLoader configLoader,
            TestUsersConfigWriter configWriter, TestUsersReporter reporter,
            CustomerAdministrationFactory administrators) {
        this.arguments = arguments;
        this.configLoader = configLoader;
        this.configWriter = configWriter;
        this.reporter = reporter;
        this.administrators = administrators;
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.SETUP_TEST_USERS_OPTION;
    }

    @Override
    public void run(String... args) {
        if (!arguments.containsOption(option())) {
            return;
        }
        var region = optional("region").orElseGet(SupervisorTestClientApplication::defaultRegion);
        var profile = optional("profile").orElse(null);
        var destination = optional("output").map(Path::of)
            .orElseGet(() -> RepositoryRoot.resolve(DEFAULT_OUTPUT.formatted(region)));

        if (optional("password").isEmpty() && !arguments.containsOption(CONFIG_ONLY_OPTION)) {
            // Checked before the banner and before any AWS call: the run cannot produce a
            // usable file without it, and finding that out after creating half the roster
            // would leave a pool nobody has the password for.
            reporter.runFailed("--password is required unless --config-only is given");
            this.exitCode = 1;
            return;
        }

        reporter.runStarting(region);
        try (var source = CloudFormationStackOutputs.forRegion(region, profile)) {
            this.exitCode = setUp(source, region, profile, destination);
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
     * @param source the stack reader to collect the pool's ids through
     * @param region the region being set up, recorded in the file
     * @param profile the named credentials profile, recorded in the file and used to administer
     * the pool
     * @param destination where to write the configuration
     * @return 0 when every customer is ready, 1 when an output is missing or any customer failed
     */
    int setUp(StackOutputSource source, String region, String profile, Path destination) {
        var outputs = readStackOutputs(source);
        var missing = REQUIRED.stream()
            .filter(output -> !outputs.containsKey(output))
            .map(StackOutput::outputKey)
            .toList();
        if (!missing.isEmpty()) {
            // Nothing is written and no user is touched: a file naming a pool that does not
            // exist is worse than no file, and the next mode to read it would fail somewhere
            // that says nothing about why.
            reporter.outputsMissing(missing);
            return 1;
        }
        var userPoolId = outputs.get(StackOutput.COGNITO_USER_POOL);
        reporter.outputsFound(userPoolId, outputs.get(StackOutput.COGNITO_CLIENT),
                outputs.get(StackOutput.SUPERVISOR_RUNTIME));

        Roster users;
        if (arguments.containsOption(CONFIG_ONLY_OPTION)) {
            users = keepExistingUsers(region, destination);
        }
        else {
            try (var administration = administrators.open(region, profile)) {
                users = createUsers(administration, userPoolId);
            }
        }

        configWriter.write(new TestUsersConfig(region, profile == null ? "default" : profile, userPoolId,
                outputs.get(StackOutput.COGNITO_CLIENT), outputs.get(StackOutput.SUPERVISOR_RUNTIME), users.users()),
                destination);
        reporter.configWritten(destination);

        reporter.renderSummary(users.ready(), users.users().size());
        return users.ready() == users.users().size() ? 0 : 1;
    }

    /**
     * Creates or updates every customer in the roster.
     * <p>
     * A customer the pool refuses is reported and the rest are still attempted -- one rejected
     * password should not decide the fate of the other nine. The run then exits non-zero, since
     * a half-seeded pool is not a state CI should read as success.
     * @param administration the open pool, closed by the caller
     * @return every customer, whether or not the pool accepted them, and how many it did
     */
    private Roster createUsers(CustomerAdministration administration, String userPoolId) {
        var password = optional("password").orElseThrow();
        var roster = TestCustomer.roster();
        reporter.creationStarting(roster.size());

        var ready = 0;
        for (TestCustomer customer : roster) {
            reporter.customerStarting(customer);
            try {
                var outcome = administration.upsert(userPoolId, customer, password);
                if (outcome == CustomerAdministration.Outcome.CREATED) {
                    reporter.customerCreated();
                }
                else {
                    reporter.customerPasswordUpdated();
                }
                ready++;
            }
            catch (AuthenticationException ex) {
                reporter.customerFailed(ex.getMessage());
            }
        }
        // Every customer is written, including any that failed: the file describes the roster
        // the deployment is meant to hold, and the count above is what says how much of it it
        // actually does.
        var users = roster.stream()
            .map(customer -> new TestUsersConfig.TestUser(customer.email(), customer.customerId(), password))
            .toList();
        return new Roster(users, ready);
    }

    /**
     * Reads back the users already in the file being rewritten, for {@code --config-only}.
     * <p>
     * Read from the destination rather than from the default location, so that an
     * {@code --output=} pointing somewhere else is rewritten from itself: taking the users
     * from one file and writing them over another is not what "keep the existing ones" means.
     * @throws com.amazonaws.guidance.customersupport.testclient.config.ConfigNotFoundException
     * when there is no file to keep the users from, which the run reports and fails on
     */
    private Roster keepExistingUsers(String region, Path destination) {
        var location = optional("config").orElseGet(() -> "file:" + destination);
        var existing = configLoader.load(location).users();
        if (existing == null || existing.isEmpty()) {
            throw new IllegalStateException("%s lists no users to keep. Run without --config-only to create them."
                .formatted(location));
        }
        reporter.creationSkipped(location, existing.size());
        // Each user keeps their own password rather than being rewritten with the first
        // user's, which stays correct if the roster ever holds differing passwords.
        return new Roster(existing, existing.size());
    }

    /**
     * @param source the stack reader to query through
     * @return the wanted outputs the stack published, by the key each lands under
     */
    private Map<StackOutput, String> readStackOutputs(StackOutputSource source) {
        var stackName = StackOutput.COGNITO_USER_POOL.stackName();
        reporter.outputsStarting(stackName);

        var published = source.outputsFor(stackName);
        var collected = new EnumMap<StackOutput, String>(StackOutput.class);
        for (StackOutput output : REQUIRED) {
            // Matched by exact output key rather than by substring ('ClientId' in key), which
            // would also match an output added later under a name ending the same way and
            // silently take the wrong one.
            var value = published.get(output.outputKey());
            if (value != null && !value.isBlank()) {
                collected.put(output, value);
            }
        }
        return collected;
    }

    private Optional<String> optional(String name) {
        var values = arguments.getOptionValues(name);
        return values == null || values.isEmpty() ? Optional.empty() : Optional.of(values.getFirst());
    }

    /**
     * The users to write and how many of them the pool is known to hold as configured.
     *
     * @param users every customer the file will list
     * @param ready how many of them the pool accepted, which is all of them when none were
     * touched
     */
    private record Roster(List<TestUsersConfig.TestUser> users, int ready) {

        private Roster {
            users = List.copyOf(users);
        }
    }
}
