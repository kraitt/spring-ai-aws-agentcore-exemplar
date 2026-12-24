package com.amazonaws.guidance.customersupport.testclient.describe;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.GatewayDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.KnowledgeBaseDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.RuntimeDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.StackDescriptions;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutputSource;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Asks AWS about every deployed resource and reports what it says, judging none of it.
 *
 * <p>
 * Every reader the checks are built on, run in turn and reported rather than judged: the
 * outputs and status of each stack, then the status of each Runtime, Gateway and Knowledge
 * Base the harvested configuration names.
 *
 * <p>
 * The checks under {@code --verify-*} call the same readers and then rule on the answers. What
 * this adds is the part they throw away: every output a stack publishes rather than only the
 * ones {@link StackOutput} harvests, and a status printed rather than compared. When a check
 * reports something missing, this is what says whether the resource is absent, misnamed, or
 * simply publishing an output under a name the harness does not know.
 */
@Component
public class ResourceDescriber {

    private final ResourceDescriptionReporter reporter;

    public ResourceDescriber(ResourceDescriptionReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param config the harvested configuration, which names the resources to describe
     * @param sources the readers to describe them through
     * @return the lookups that could not be made at all, empty when everything answered. A
     * resource that is absent is not one of these: that is an answer, and this mode reports it
     */
    public List<String> describe(SetupConfig config, Sources sources) {
        var failures = new ArrayList<String>();

        reporter.sectionStarting("CloudFormation Stacks");
        var known = Arrays.stream(StackOutput.values()).map(StackOutput::outputKey).toList();
        for (var stackName : StackOutput.stackNames()) {
            try {
                reporter.stack(stackName, sources.stacks().describeStatus(stackName).orElse(null));
                reporter.stackOutputs(sources.outputs().outputsFor(stackName), known);
            }
            catch (RuntimeException ex) {
                // Deliberately broad: the stack reader raises ResourceLookupException and the
                // output reader SetupException for the same underlying failure, and neither is
                // worth stopping the whole sweep for.
                reporter.unreadable(stackName, messageOf(ex));
                failures.add("%s could not be described: %s".formatted(stackName, messageOf(ex)));
            }
        }
        reporter.legend();

        describeGroup(config, StackOutput.Group.RUNTIMES, "AgentCore Runtimes", failures, (output, value) -> {
            // The configuration records an ARN and the API takes an id, which is its last
            // segment. GetAgentRuntime has no parameter that accepts the ARN itself.
            var runtimeId = value.substring(value.lastIndexOf('/') + 1);
            reporter.resource(output.label(), runtimeId, sources.runtimes().describeStatus(runtimeId).orElse(null));
        });

        describeGroup(config, StackOutput.Group.GATEWAYS, "AgentCore Gateways", failures, (output, value) -> {
            reporter.resource(output.label(), value, sources.gateways().describeStatus(value).orElse(null));
            reporter.targets(sources.gateways().listTargetNames(value).orElse(List.of()));
        });

        describeGroup(config, StackOutput.Group.KNOWLEDGE_BASES, "Knowledge Bases", failures, (output, value) -> {
            var knowledgeBase = sources.knowledgeBases().describe(value).orElse(null);
            reporter.resource(output.label(), value, knowledgeBase == null ? null
                    : "%s (%s)".formatted(knowledgeBase.status(), knowledgeBase.name()));
        });

        return failures;
    }

    /**
     * Describes every resource in one group of the harvested configuration.
     * @param failures collects the lookups that could not be made
     * @param description what to do with one that the configuration names
     */
    private void describeGroup(SetupConfig config, StackOutput.Group group, String heading, List<String> failures,
            Description description) {
        reporter.sectionStarting(heading);
        for (var output : StackOutput.values()) {
            if (output.group() != group) {
                continue;
            }
            var value = config.value(output).orElse(null);
            if (value == null) {
                // Reported rather than skipped: an unconfigured resource is exactly what a
                // reader running this mode is usually trying to find.
                reporter.notConfigured(output.label());
                continue;
            }
            try {
                description.describe(output, value);
            }
            catch (ResourceLookupException ex) {
                reporter.unreadable(output.label(), messageOf(ex));
                failures.add("%s could not be described: %s".formatted(output.label(), messageOf(ex)));
            }
        }
    }

    private static String messageOf(Exception ex) {
        return ex.getMessage() == null ? ex.toString() : ex.getMessage();
    }

    /** Describes one resource the configuration names. */
    @FunctionalInterface
    private interface Description {

        void describe(StackOutput output, String value);
    }

    /**
     * The readers this mode describes through, one per AWS API it calls.
     *
     * @param stacks CloudFormation, for stack statuses
     * @param outputs CloudFormation, for stack outputs. Separate from {@code stacks} because
     * the harness already had two readers over the same API -- one for the setup step and one
     * for the stack check -- and this mode uses both rather than adding a third
     * @param runtimes the AgentCore control plane, for runtime statuses
     * @param gateways the AgentCore control plane, for gateway statuses and targets
     * @param knowledgeBases the Bedrock Agent API, for knowledge base statuses
     */
    public record Sources(StackDescriptions stacks, StackOutputSource outputs, RuntimeDescriptions runtimes,
            GatewayDescriptions gateways, KnowledgeBaseDescriptions knowledgeBases) {
    }
}
