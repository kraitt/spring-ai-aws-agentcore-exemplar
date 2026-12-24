package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.DefaultApplicationArguments;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayVerificationRunnerTest {

    private static final String COMPLETE_CONFIG = """
            {
              "aws_region": "eu-west-1",
              "order_mgmt_gateway_id": "gw-order",
              "personalization_gateway_id": "gw-personalization",
              "product_recommendation_sponsored_gateway_id": "gw-sponsored",
              "product_recommendation_organic_gateway_id": "gw-organic",
              "troubleshooting_gateway_id": "gw-troubleshooting"
            }""";

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final CheckReporter frame = new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8));

    /** Every region the runner opened a reader for, so the tests can see which one it used. */
    private final List<String> opened = new ArrayList<>();

    @TempDir
    private Path tempDir;

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /**
     * @param args the command line, the config file's location aside
     * @param descriptions what the reader the runner opens will answer
     * @return a runner reading a temporary configuration rather than the repository's
     */
    private GatewayVerificationRunner runner(List<String> args, GatewayDescriptions descriptions) {
        return new GatewayVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), new GatewayValidator(new GatewayReporter(frame)), frame,
                (region, profile) -> {
                    opened.add(region);
                    return descriptions;
                });
    }

    /** @return a reader answering as a healthy deployment would */
    private static GatewayDescriptions healthy() {
        return new GatewayDescriptions() {
            @Override
            public Optional<String> describeStatus(String gatewayId) {
                return Optional.of("READY");
            }

            @Override
            public Optional<List<String>> listTargetNames(String gatewayId) {
                return Optional.of(switch (gatewayId) {
                    case "gw-order" -> List.of("orders", "inventory");
                    case "gw-personalization" -> List.of("customer-database", "browsing-kb");
                    case "gw-sponsored" -> List.of("sponsored-products");
                    case "gw-organic" -> List.of("organic-products");
                    case "gw-troubleshooting" -> List.of("kb-query");
                    default -> throw new AssertionError("unexpected gateway " + gatewayId);
                });
            }
        };
    }

    /** Runs the check against a configuration file holding the given JSON. */
    private GatewayVerificationRunner check(String json, GatewayDescriptions descriptions) throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), json);
        var args = List.of("--verify-gateways", "--test-config=" + configFile);
        var runner = runner(args, descriptions);
        runner.run(args.toArray(String[]::new));
        return runner;
    }

    @Test
    void doesNothingWithoutTheVerifyGatewaysFlag() {
        var runner = runner(List.of("--agent=order"), healthy());

        runner.run("--agent=order");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void doesNothingWhenAnotherModeWasSelectedInstead() {
        var runner = runner(List.of("--verify-cognito"), healthy());

        runner.run("--verify-cognito");

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).isEmpty();
    }

    @Test
    void passesAHealthyDeployment() throws IOException {
        var runner = check(COMPLETE_CONFIG, healthy());

        assertThat(runner.getExitCode()).isZero();
        assertThat(output()).contains("Test: Gateways Validation")
            .contains("Region: eu-west-1")
            .contains("Checking Gateways...")
            .contains("  Order Management Gateway: READY")
            .contains("    Targets: orders, inventory")
            .contains("PASSED: All gateways are active with expected targets");
    }

    @Test
    void checksTheRegionTheConfigurationRecords() throws IOException {
        check(COMPLETE_CONFIG, healthy());

        assertThat(opened).containsExactly("eu-west-1");
    }

    @Test
    void failsAndListsTheIssuesFound() throws IOException {
        var runner = check("""
                {"aws_region": "eu-west-1", "order_mgmt_gateway_id": "gw-order"}""", healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(output()).contains("FAILED: Gateway validation issues found")
            .contains("Issues:")
            .contains("  - Personalization gateway ID not found in configuration")
            .contains("  - Troubleshooting gateway ID not found in configuration");
    }

    @Test
    void reportsAMissingConfigurationRatherThanCheckingNothing() {
        var absent = tempDir.resolve("absent.json");
        var args = List.of("--verify-gateways", "--test-config=" + absent);
        var runner = runner(args, healthy());

        runner.run(args.toArray(String[]::new));

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("Test: Gateways Validation")
            .contains("ERROR: Configuration file not found")
            .contains("--setup");
    }

    @Test
    void reportsAConfigurationThatNamesNoRegion() throws IOException {
        var runner = check("""
                {"order_mgmt_gateway_id": "gw-order"}""", healthy());

        assertThat(runner.getExitCode()).isOne();
        assertThat(opened).isEmpty();
        assertThat(output()).contains("ERROR: ").contains("does not name aws_region");
    }

    @Test
    void reportsAReaderThatCouldNotBeOpened() throws IOException {
        var configFile = Files.writeString(tempDir.resolve("test-config.json"), COMPLETE_CONFIG);
        var args = List.of("--verify-gateways", "--test-config=" + configFile);
        var failing = new GatewayVerificationRunner(new DefaultApplicationArguments(args.toArray(String[]::new)),
                new SetupConfigReader(new ObjectMapper()), new GatewayValidator(new GatewayReporter(frame)), frame,
                (region, profile) -> {
                    throw new IllegalStateException("no credentials for " + region);
                });

        failing.run(args.toArray(String[]::new));

        assertThat(failing.getExitCode()).isOne();
        assertThat(output()).contains("ERROR: no credentials for eu-west-1");
    }
}
