package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks that every Gateway the deployment declares is active and carries the targets the
 * agents call.
 *
 * <p>
 * Unlike the Cognito check, this one carries on after an issue and reports every gateway: the
 * gateways are independent of each other, so stopping at the first would hide how much of the
 * deployment is actually broken. Within one gateway the checking does stop, since nothing
 * further can be learned about a gateway that is not there or could not be read.
 */
@Component
public class GatewayValidator {

    /**
     * The statuses a healthy gateway reports. {@code READY} is what the control plane
     * currently returns; {@code ACTIVE} is allowed too rather than betting on which one a
     * given service version uses.
     */
    private static final List<String> HEALTHY_STATUSES = List.of("ACTIVE", "READY");

    private final GatewayReporter reporter;

    public GatewayValidator(GatewayReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param descriptions the reader to describe the gateways through
     * @param config the harvested configuration naming them
     * @return the issues found, empty when every gateway is active with its expected targets
     */
    public List<String> validate(GatewayDescriptions descriptions, SetupConfig config) {
        var issues = new ArrayList<String>();
        for (ExpectedGateway gateway : ExpectedGateway.values()) {
            var gatewayId = config.value(gateway.output()).orElse(null);
            if (gatewayId == null) {
                issues.add("%s gateway ID not found in configuration".formatted(gateway.label()));
                continue;
            }
            try {
                check(descriptions, gateway, gatewayId, issues);
            }
            catch (ResourceLookupException ex) {
                issues.add("Failed to check %s gateway: %s".formatted(gateway.label(), ex.getMessage()));
            }
        }
        return issues;
    }

    /**
     * Checks one gateway, adding what is wrong with it to {@code issues}.
     * @param descriptions the reader to describe it through
     * @param gateway the gateway being checked
     * @param gatewayId its id, as the configuration names it
     * @param issues the issues found so far, appended to
     */
    private void check(GatewayDescriptions descriptions, ExpectedGateway gateway, String gatewayId,
            List<String> issues) {
        var status = descriptions.describeStatus(gatewayId);
        if (status.isEmpty()) {
            issues.add("%s gateway not found: %s".formatted(gateway.label(), gatewayId));
            return;
        }
        reporter.gatewayFound(gateway.label(), status.get());
        if (!HEALTHY_STATUSES.contains(status.get())) {
            // Reported, and its targets still listed: a gateway mid-update carries the
            // targets it will have, which is worth seeing alongside the status.
            issues.add("%s gateway is not active: %s".formatted(gateway.label(), status.get()));
        }

        var targetNames = descriptions.listTargetNames(gatewayId);
        if (targetNames.isEmpty()) {
            issues.add("%s gateway not found: %s".formatted(gateway.label(), gatewayId));
            return;
        }
        reporter.targetsFound(targetNames.get());
        for (String expected : gateway.expectedTargets()) {
            if (!targetNames.get().contains(expected)) {
                issues.add("%s gateway missing target: %s".formatted(gateway.label(), expected));
            }
        }
    }
}
