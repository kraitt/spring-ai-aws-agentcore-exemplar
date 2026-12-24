package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class GatewayValidatorTest {

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final GatewayValidator validator = new GatewayValidator(
            new GatewayReporter(new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8))));

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return the id the configuration gives a gateway, so a fake reader can key on it */
    private static String idOf(ExpectedGateway gateway) {
        return "gw-" + gateway.name().toLowerCase();
    }

    /** @return a configuration naming every gateway, as a complete setup run leaves it */
    private static SetupConfig everyGateway() {
        var outputs = new EnumMap<StackOutput, String>(StackOutput.class);
        for (ExpectedGateway gateway : ExpectedGateway.values()) {
            outputs.put(gateway.output(), idOf(gateway));
        }
        return SetupConfig.of("eu-west-1", outputs);
    }

    /** @return a reader answering as a healthy deployment would */
    private static GatewayDescriptions healthy() {
        return describing(id -> Optional.of("READY"), id -> Optional.of(targetsOf(id)));
    }

    /** @return the targets the gateway with that id is expected to carry */
    private static List<String> targetsOf(String gatewayId) {
        for (ExpectedGateway gateway : ExpectedGateway.values()) {
            if (idOf(gateway).equals(gatewayId)) {
                return gateway.expectedTargets();
            }
        }
        throw new AssertionError("no gateway has id " + gatewayId);
    }

    private static GatewayDescriptions describing(Function<String, Optional<String>> status,
            Function<String, Optional<List<String>>> targets) {
        return new GatewayDescriptions() {
            @Override
            public Optional<String> describeStatus(String gatewayId) {
                return status.apply(gatewayId);
            }

            @Override
            public Optional<List<String>> listTargetNames(String gatewayId) {
                return targets.apply(gatewayId);
            }
        };
    }

    /** @return a reader answering as a healthy deployment would, the named gateway aside */
    private static GatewayDescriptions healthyExcept(ExpectedGateway gateway,
            Function<String, Optional<String>> status, Function<String, Optional<List<String>>> targets) {
        return describing(id -> idOf(gateway).equals(id) ? status.apply(id) : Optional.of("READY"),
                id -> idOf(gateway).equals(id) ? targets.apply(id) : Optional.of(targetsOf(id)));
    }

    @Test
    void passesADeploymentWhereEveryGatewayIsReadyWithItsTargets() {
        var issues = validator.validate(healthy(), everyGateway());

        assertThat(issues).isEmpty();
        assertThat(output()).contains("  Order Management Gateway: READY")
            .contains("    Targets: orders, inventory")
            .contains("  Personalization Gateway: READY")
            .contains("    Targets: customer-database, browsing-kb")
            .contains("  Product Recommendation (Sponsored) Gateway: READY")
            .contains("  Product Recommendation (Organic) Gateway: READY")
            .contains("  Troubleshooting Gateway: READY")
            .contains("    Targets: kb-query");
    }

    @Test
    void acceptsTheActiveStatusAsWellAsReady() {
        var active = describing(id -> Optional.of("ACTIVE"), id -> Optional.of(targetsOf(id)));

        assertThat(validator.validate(active, everyGateway())).isEmpty();
    }

    @Test
    void failsAGatewayThatIsNeitherActiveNorReady() {
        var updating = healthyExcept(ExpectedGateway.PERSONALIZATION, id -> Optional.of("UPDATING"),
                id -> Optional.of(targetsOf(id)));

        var issues = validator.validate(updating, everyGateway());

        assertThat(issues).containsExactly("Personalization gateway is not active: UPDATING");
        // The targets are still listed: a gateway mid-update carries what it will have.
        assertThat(output()).contains("  Personalization Gateway: UPDATING")
            .contains("    Targets: customer-database, browsing-kb");
    }

    @Test
    void failsAGatewayMissingAnExpectedTarget() {
        var missingTarget = healthyExcept(ExpectedGateway.ORDER_MANAGEMENT, id -> Optional.of("READY"),
                id -> Optional.of(List.of("orders")));

        assertThat(validator.validate(missingTarget, everyGateway()))
            .containsExactly("Order Management gateway missing target: inventory");
    }

    @Test
    void failsAGatewayCarryingNoTargetsAtAll() {
        var noTargets = healthyExcept(ExpectedGateway.TROUBLESHOOTING, id -> Optional.of("READY"),
                id -> Optional.of(List.of()));

        assertThat(validator.validate(noTargets, everyGateway()))
            .containsExactly("Troubleshooting gateway missing target: kb-query");
        assertThat(output()).contains("    Targets: " + System.lineSeparator());
    }

    @Test
    void ignoresTargetsBeyondTheExpectedOnes() {
        var extraTarget = healthyExcept(ExpectedGateway.TROUBLESHOOTING, id -> Optional.of("READY"),
                id -> Optional.of(List.of("kb-query", "an-extra-target")));

        assertThat(validator.validate(extraTarget, everyGateway())).isEmpty();
    }

    @Test
    void failsAGatewayThatDoesNotExist() {
        var absent = healthyExcept(ExpectedGateway.TROUBLESHOOTING, id -> Optional.empty(), id -> {
            throw new AssertionError("the targets should not be listed for a gateway that is not there");
        });

        assertThat(validator.validate(absent, everyGateway()))
            .containsExactly("Troubleshooting gateway not found: " + idOf(ExpectedGateway.TROUBLESHOOTING));
    }

    @Test
    void failsAGatewayWhoseTargetsSayItDisappeared() {
        var vanished = healthyExcept(ExpectedGateway.ORDER_MANAGEMENT, id -> Optional.of("READY"),
                id -> Optional.empty());

        assertThat(validator.validate(vanished, everyGateway()))
            .containsExactly("Order Management gateway not found: " + idOf(ExpectedGateway.ORDER_MANAGEMENT));
    }

    @Test
    void reportsAGatewayThatCouldNotBeDescribed() {
        var failing = healthyExcept(ExpectedGateway.PERSONALIZATION, id -> {
            throw new ResourceLookupException("User is not authorized to perform: bedrock-agentcore:GetGateway");
        }, id -> Optional.of(targetsOf(id)));

        assertThat(validator.validate(failing, everyGateway())).containsExactly(
                "Failed to check Personalization gateway: "
                        + "User is not authorized to perform: bedrock-agentcore:GetGateway");
    }

    @Test
    void reportsTargetsThatCouldNotBeListed() {
        var failing = healthyExcept(ExpectedGateway.PERSONALIZATION, id -> Optional.of("READY"), id -> {
            throw new ResourceLookupException("Rate exceeded");
        });

        assertThat(validator.validate(failing, everyGateway()))
            .containsExactly("Failed to check Personalization gateway: Rate exceeded");
    }

    @Test
    void failsWhenTheConfigurationNamesNoGatewayAtAll() {
        var issues = validator.validate(healthy(), SetupConfig.of("eu-west-1", Map.of()));

        assertThat(issues).containsExactly("Order Management gateway ID not found in configuration",
                "Personalization gateway ID not found in configuration",
                "Product Recommendation (Sponsored) gateway ID not found in configuration",
                "Product Recommendation (Organic) gateway ID not found in configuration",
                "Troubleshooting gateway ID not found in configuration");
        assertThat(output()).isEmpty();
    }

    @Test
    void keepsCheckingTheOtherGatewaysAfterOneFails() {
        var twoBroken = describing(id -> idOf(ExpectedGateway.ORDER_MANAGEMENT).equals(id) ? Optional.empty()
                : Optional.of("READY"),
                id -> idOf(ExpectedGateway.TROUBLESHOOTING).equals(id) ? Optional.of(List.of())
                        : Optional.of(targetsOf(id)));

        var issues = validator.validate(twoBroken, everyGateway());

        assertThat(issues).containsExactly("Order Management gateway not found: " + idOf(ExpectedGateway.ORDER_MANAGEMENT),
                "Troubleshooting gateway missing target: kb-query");
        // The healthy gateways between the two broken ones were still reported.
        assertThat(output()).contains("  Personalization Gateway: READY")
            .contains("  Product Recommendation (Organic) Gateway: READY");
    }

    @Test
    void checksTheGatewaysInTheOrderTheTableDeclaresThem() {
        var described = new ArrayList<String>();
        var recording = describing(id -> {
            described.add(id);
            return Optional.of("READY");
        }, id -> Optional.of(targetsOf(id)));

        validator.validate(recording, everyGateway());

        assertThat(described).containsExactly(idOf(ExpectedGateway.ORDER_MANAGEMENT),
                idOf(ExpectedGateway.PERSONALIZATION), idOf(ExpectedGateway.PRODUCT_RECOMMENDATION_SPONSORED),
                idOf(ExpectedGateway.PRODUCT_RECOMMENDATION_ORGANIC), idOf(ExpectedGateway.TROUBLESHOOTING));
    }
}
