package com.amazonaws.guidance.customersupport.testclient;

import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig.TestUser;
import com.amazonaws.guidance.customersupport.testclient.report.TestOutcome;
import org.junit.jupiter.api.Test;
import org.springframework.boot.DefaultApplicationArguments;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class TestRunnerTest {

    private static final List<TestUser> USERS = List.of(new TestUser("a@example.com", "c001", "pw"),
            new TestUser("b@example.com", "c002", "pw"), new TestUser("c@example.com", "c003", "pw"));

    private static DefaultApplicationArguments args(String... values) {
        return new DefaultApplicationArguments(values);
    }

    @Test
    void runsEveryScenarioByDefault() {
        assertThat(TestRunner.selectScenarios(args())).containsExactly(AgentScenario.values());
    }

    @Test
    void runsEveryScenarioWhenAskedForAll() {
        assertThat(TestRunner.selectScenarios(args("--agent=all"))).containsExactly(AgentScenario.values());
    }

    @Test
    void runsASingleNamedScenario() {
        assertThat(TestRunner.selectScenarios(args("--agent=product"))).containsExactly(AgentScenario.PRODUCT);
    }

    @Test
    void rejectsAnUnknownScenarioName() {
        assertThatThrownBy(() -> TestRunner.selectScenarios(args("--agent=nope")))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void testsTheFirstCustomerByDefault() {
        assertThat(TestRunner.selectCustomers(args(), USERS)).containsExactly(USERS.getFirst());
    }

    @Test
    void testsEveryCustomerWhenAskedForAll() {
        assertThat(TestRunner.selectCustomers(args("--customer=all"), USERS)).isEqualTo(USERS);
    }

    @Test
    void testsACommaSeparatedSelectionInTheOrderGiven() {
        assertThat(TestRunner.selectCustomers(args("--customer=2,0"), USERS)).containsExactly(USERS.get(2),
                USERS.getFirst());
    }

    @Test
    void toleratesSpacesAroundCustomerIndices() {
        assertThat(TestRunner.selectCustomers(args("--customer=0, 1"), USERS)).containsExactly(USERS.get(0),
                USERS.get(1));
    }

    @Test
    void rejectsACustomerIndexOutOfRange() {
        assertThatThrownBy(() -> TestRunner.selectCustomers(args("--customer=9"), USERS))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("9")
                .hasMessageContaining("0-2");
    }

    @Test
    void rejectsACustomerArgumentThatIsNotANumber() {
        assertThatThrownBy(() -> TestRunner.selectCustomers(args("--customer=first"), USERS))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("first");
    }

    @Test
    void failsTheRunWhenAnyScenarioFailed() {
        assertThat(TestRunner.exitCodeFor(List.of(new TestOutcome("c001", AgentScenario.ORDER, true),
                new TestOutcome("c001", AgentScenario.MULTI, false)))).isEqualTo(1);
    }

    @Test
    void passesTheRunWhenEveryScenarioPassed() {
        assertThat(TestRunner.exitCodeFor(List.of(new TestOutcome("c001", AgentScenario.ORDER, true)))).isZero();
    }

    @Test
    void failsARunThatExecutedNothing() {
        // An empty run means the selection matched no work; passing would hide that.
        assertThat(TestRunner.exitCodeFor(List.of())).isEqualTo(1);
    }

    @Test
    void standsAsideForTheSetupMode() {
        // The collaborators are null: the point is that --setup returns before any of them
        // is touched, so the setup run is not preceded by a doomed scenario run.
        var runner = new TestRunner(args("--setup"), null, null, null, null);

        runner.run("--setup");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheCognitoCheck() {
        var runner = new TestRunner(args("--verify-cognito"), null, null, null, null);

        runner.run("--verify-cognito");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheGatewayCheck() {
        var runner = new TestRunner(args("--verify-gateways"), null, null, null, null);

        runner.run("--verify-gateways");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheKnowledgeBaseCheck() {
        var runner = new TestRunner(args("--verify-knowledge-bases"), null, null, null, null);

        runner.run("--verify-knowledge-bases");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheMemoryCheck() {
        var runner = new TestRunner(args("--verify-memory"), null, null, null, null);

        runner.run("--verify-memory");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheRuntimeCheck() {
        var runner = new TestRunner(args("--verify-runtimes"), null, null, null, null);

        runner.run("--verify-runtimes");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheStackCheck() {
        var runner = new TestRunner(args("--verify-stacks"), null, null, null, null);

        runner.run("--verify-stacks");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheOrderManagementCheck() {
        var runner = new TestRunner(args("--verify-order-management"), null, null, null, null);

        runner.run("--verify-order-management");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForThePersonalizationCheck() {
        var runner = new TestRunner(args("--verify-personalization"), null, null, null, null);

        runner.run("--verify-personalization");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheProductRecommendationCheck() {
        var runner = new TestRunner(args("--verify-product-recommendation"), null, null, null, null);

        runner.run("--verify-product-recommendation");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheOrderDelegationCheck() {
        var runner = new TestRunner(args("--verify-delegation-order"), null, null, null, null);

        runner.run("--verify-delegation-order");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForThePersonalizationDelegationCheck() {
        var runner = new TestRunner(args("--verify-delegation-personalization"), null, null, null, null);

        runner.run("--verify-delegation-personalization");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheProductDelegationCheck() {
        var runner = new TestRunner(args("--verify-delegation-product"), null, null, null, null);

        runner.run("--verify-delegation-product");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheTroubleshootingDelegationCheck() {
        var runner = new TestRunner(args("--verify-delegation-troubleshooting"), null, null, null, null);

        runner.run("--verify-delegation-troubleshooting");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheBrowserDelegationCheck() {
        var runner = new TestRunner(args("--verify-delegation-browser"), null, null, null, null);

        runner.run("--verify-delegation-browser");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheSupervisorBasicCheck() {
        var runner = new TestRunner(args("--verify-supervisor-basic"), null, null, null, null);

        runner.run("--verify-supervisor-basic");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheAuthenticationCheck() {
        var runner = new TestRunner(args("--verify-authentication"), null, null, null, null);

        runner.run("--verify-authentication");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheResourceDescriptionMode() {
        var runner = new TestRunner(args("--describe-resources"), null, null, null, null);

        runner.run("--describe-resources");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheConfigurationCheck() {
        var runner = new TestRunner(args("--verify-config"), null, null, null, null);

        runner.run("--verify-config");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheContextPropagationCheck() {
        var runner = new TestRunner(args("--verify-context-propagation"), null, null, null, null);

        runner.run("--verify-context-propagation");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheStructureCheck() {
        var runner = new TestRunner(args("--verify-structure"), null, null, null, null);

        runner.run("--verify-structure");

        assertThat(runner.getExitCode()).isZero();
    }

    @Test
    void standsAsideForTheTroubleshootingCheck() {
        var runner = new TestRunner(args("--verify-troubleshooting"), null, null, null, null);

        runner.run("--verify-troubleshooting");

        assertThat(runner.getExitCode()).isZero();
    }
}
