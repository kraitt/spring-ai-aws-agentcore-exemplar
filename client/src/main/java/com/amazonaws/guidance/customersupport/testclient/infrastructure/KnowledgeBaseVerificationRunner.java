package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.SupervisorTestClientApplication;
import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.DeploymentCheckRunner;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfigReader;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.ApplicationArguments;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The Knowledge Base validation mode: reads the configuration the setup mode harvested and
 * checks that every Knowledge Base it names is ACTIVE.
 *
 * <p>
 * Selected with {@code --verify-knowledge-bases}. Without it this does nothing and another
 * mode runs instead, so one jar covers setup, the checks, and the scenarios; see
 * {@link SupervisorTestClientApplication#VERIFY_KNOWLEDGE_BASES_OPTION}. For the options every
 * check accepts, see {@link DeploymentCheckRunner}.
 */
@Component
public class KnowledgeBaseVerificationRunner extends DeploymentCheckRunner {

    private final KnowledgeBaseValidator validator;

    private final KnowledgeBaseDescriptionsFactory descriptionsFactory;

    /**
     * Wired by Spring, reading the knowledge bases through the SDK.
     * <p>
     * Annotated because there are two constructors and the container cannot otherwise tell
     * which to use; tests take the other and supply a reader that needs no credentials.
     */
    @Autowired
    public KnowledgeBaseVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            KnowledgeBaseValidator validator, CheckReporter reporter) {
        this(arguments, configReader, validator, reporter, BedrockAgentKnowledgeBaseDescriptions::forRegion);
    }

    KnowledgeBaseVerificationRunner(ApplicationArguments arguments, SetupConfigReader configReader,
            KnowledgeBaseValidator validator, CheckReporter reporter,
            KnowledgeBaseDescriptionsFactory descriptionsFactory) {
        super(arguments, configReader, reporter);
        this.validator = validator;
        this.descriptionsFactory = descriptionsFactory;
    }

    @Override
    public String option() {
        return SupervisorTestClientApplication.VERIFY_KNOWLEDGE_BASES_OPTION;
    }

    @Override
    protected String title() {
        return "Test: Knowledge Bases Validation";
    }

    @Override
    protected String subject() {
        return "Checking Knowledge Bases...";
    }

    @Override
    protected String passedMessage() {
        return "PASSED: All Knowledge Bases are active";
    }

    @Override
    protected String failedMessage() {
        return "FAILED: Knowledge Base validation issues found";
    }

    @Override
    protected List<String> check(String region, String profile, SetupConfig config) {
        try (var descriptions = descriptionsFactory.open(region, profile)) {
            return validator.validate(descriptions, config);
        }
    }
}
