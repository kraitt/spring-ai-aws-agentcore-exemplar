package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Checks that every Knowledge Base the deployment declares is ACTIVE.
 *
 * <p>
 * Both are reported however the first one turns out: they back different agents, so which of
 * them is unhealthy is exactly what the reader needs to know.
 */
@Component
public class KnowledgeBaseValidator {

    /** The only status a knowledge base can be queried in; anything else is an issue. */
    private static final String HEALTHY_STATUS = "ACTIVE";

    private final KnowledgeBaseReporter reporter;

    public KnowledgeBaseValidator(KnowledgeBaseReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param descriptions the reader to describe the knowledge bases through
     * @param config the harvested configuration naming them
     * @return the issues found, empty when every knowledge base is active
     */
    public List<String> validate(KnowledgeBaseDescriptions descriptions, SetupConfig config) {
        var issues = new ArrayList<String>();
        for (ExpectedKnowledgeBase knowledgeBase : ExpectedKnowledgeBase.values()) {
            var id = config.value(knowledgeBase.output()).orElse(null);
            if (id == null) {
                issues.add("%s Knowledge Base ID not found in configuration".formatted(knowledgeBase.label()));
                continue;
            }
            try {
                check(descriptions, knowledgeBase, id, issues);
            }
            catch (ResourceLookupException ex) {
                issues.add("Failed to check %s Knowledge Base: %s".formatted(knowledgeBase.label(), ex.getMessage()));
            }
        }
        return issues;
    }

    /**
     * Checks one knowledge base, adding what is wrong with it to {@code issues}.
     * @param descriptions the reader to describe it through
     * @param knowledgeBase the knowledge base being checked
     * @param id its id, as the configuration names it
     * @param issues the issues found so far, appended to
     */
    private void check(KnowledgeBaseDescriptions descriptions, ExpectedKnowledgeBase knowledgeBase, String id,
            List<String> issues) {
        var described = descriptions.describe(id);
        if (described.isEmpty()) {
            issues.add("%s Knowledge Base not found: %s".formatted(knowledgeBase.label(), id));
            return;
        }
        reporter.knowledgeBaseFound(knowledgeBase.label(), described.get().name(), described.get().status());
        if (!HEALTHY_STATUS.equals(described.get().status())) {
            issues.add("%s Knowledge Base is not ACTIVE: %s".formatted(knowledgeBase.label(),
                    described.get().status()));
        }
    }
}
