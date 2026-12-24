package com.amazonaws.guidance.customersupport.testclient.describe;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.BedrockAgentCoreGatewayDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.BedrockAgentCoreRuntimeDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.BedrockAgentKnowledgeBaseDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.CloudFormationStackDescriptions;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.GatewayDescriptionsFactory;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.KnowledgeBaseDescriptionsFactory;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.RuntimeDescriptionsFactory;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.StackDescriptionsFactory;
import com.amazonaws.guidance.customersupport.testclient.setup.CloudFormationStackOutputs;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutputSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * The resource description mode: asks AWS about every deployed resource and prints what it
 * says.
 *
 * <p>
 * Every read it does already backs a check ({@code --verify-stacks},
 * {@code --verify-runtimes}, {@code --verify-gateways}, {@code --verify-knowledge-bases} and
 * the harvesting {@code --setup} does), so this flag adds no reading the harness could not
 * already do. What it adds is the answers themselves, unjudged: a status printed rather than
 * compared against a list of acceptable ones, and every output a stack publishes rather than
 * only the ones the setup step harvests.
 *
 * <p>
 * That makes this the flag to reach for when a check reports something missing and the next
 * question is why -- whether the resource is absent, or present under a name this harness does
 * not know.
 *
 * <p>
 * Selected with {@code --describe-resources}. Without it this does nothing and another mode
 * runs instead; see {@link SupervisorTestClientApplication#DESCRIBE_RESOURCES_OPTION}. For the
 * options every mode of this kind accepts, see {@link DeploymentCheckRunner}. It exits non-zero
 * only when a lookup could not be made at all: a resource that is absent is an answer, and this
 * mode reports it rather than failing on it.
 */
@Component
public class ResourceDescriptionRunner extends DeploymentCheckRunner {

    private final ResourceDescriber describer;

    private final StackDescriptionsFactory stacks;

    private final StackOutputsFactory outputs;

    private final RuntimeDescriptionsFactory runtimes;

    private final GatewayDescriptionsFactory gateways;

    private final KnowledgeBaseDescriptionsFactory knowledgeBases;

    /**
     * Wired by Spring, reading every API through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply readers that need no credentials.
     */
    @Autowired
    public ResourceDescriptionRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            ResourceDescriber describer, CheckReporter reporter) {
        this(arguments, configReader, describer, reporter, CloudFormationStackDescriptions::forRegion,
                ResourceDescriptionRunner::openStackOutputs, BedrockAgentCoreRuntimeDescriptions::forRegion,
                BedrockAgentCoreGatewayDescriptions::forRegion, BedrockAgentKnowledgeBaseDescriptions::forRegion);
    }

    /**
     * @return the setup step's own output reader, adapted to close the way this mode's other
     * readers do. {@link CloudFormationStackOutputs} is closeable already; what it is not is
     * declared as such in {@link StackOutputSource}, which the setup step reaches it through
     * and which needs no closing because that step builds its reader directly
     */
    private static StackOutputsFactory.CloseableStackOutputs openStackOutputs(String region, String profile) {
        var reader = CloudFormationStackOutputs.forRegion(region, profile);
        return new StackOutputsFactory.CloseableStackOutputs() {
            @Override
            public Map<String, String> outputsFor(String stackName) {
                return reader.outputsFor(stackName);
            }

            @Override
            public void close() {
                reader.close();
            }
        };
    }

    ResourceDescriptionRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            ResourceDescriber describer, CheckReporter reporter, StackDescriptionsFactory stacks,
            StackOutputsFactory outputs, RuntimeDescriptionsFactory runtimes, GatewayDescriptionsFactory gateways,
            KnowledgeBaseDescriptionsFactory knowledgeBases) {
        super(arguments, configReader, reporter);
        this.describer = describer;
        this.stacks = stacks;
        this.outputs = outputs;
        this.runtimes = runtimes;
        this.gateways = gateways;
        this.knowledgeBases = knowledgeBases;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.DESCRIBE_RESOURCES_OPTION;
    }

    @Override
    protected String title() {
        return "Describe: Deployed Resources";
    }

    @Override
    protected String subject() {
        return "Describing deployed resources...";
    }

    @Override
    protected String passedMessage() {
        return "Described every resource the configuration names";
    }

    @Override
    protected String failedMessage() {
        return "Some resources could not be described";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        try (var stackReader = stacks.open(region, profile);
                var outputReader = outputs.open(region, profile);
                var runtimeReader = runtimes.open(region, profile);
                var gatewayReader = gateways.open(region, profile);
                var knowledgeBaseReader = knowledgeBases.open(region, profile)) {
            return describer.describe(config,
                    new ResourceDescriber.Sources(stackReader, outputReader, runtimeReader, gatewayReader,
                            knowledgeBaseReader));
        }
    }

    /**
     * Opens a stack output reader for a region.
     * <p>
     * The setup step builds its own directly, having no need to stand one in; this mode does,
     * so the factory lives here rather than beside {@link StackOutputSource}.
     */
    @FunctionalInterface
    interface StackOutputsFactory {

        /**
         * @param region the region the stacks are deployed in
         * @param profile the named credentials profile, null or blank for the default chain
         * @return a reader the caller must close
         */
        CloseableStackOutputs open(String region, String profile);

        /** A {@link StackOutputSource} the caller must close. */
        interface CloseableStackOutputs extends StackOutputSource, AutoCloseable {

            @Override
            default void close() {
            }
        }
    }
}
