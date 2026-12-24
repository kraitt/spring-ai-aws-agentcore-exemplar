package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;

/**
 * Every Knowledge Base the deployment declares.
 *
 * <p>
 * The order is the order the check reports them in. Which configuration field holds each id is
 * the one thing that is easy to get wrong -- the personalization base is written as plain
 * {@code kb_id} -- so it is recorded here rather than spelled out at each use.
 */
public enum ExpectedKnowledgeBase {

    PERSONALIZATION("Personalization", StackOutput.PERSONALIZATION_KNOWLEDGE_BASE),
    TROUBLESHOOTING("Troubleshooting", StackOutput.TROUBLESHOOTING_KNOWLEDGE_BASE);

    private final String label;

    private final StackOutput output;

    ExpectedKnowledgeBase(String label, StackOutput output) {
        this.label = label;
        this.output = output;
    }

    /** @return how the check names this knowledge base in its output and its issues */
    public String label() {
        return label;
    }

    /** @return the harvested configuration field holding this knowledge base's id */
    public StackOutput output() {
        return output;
    }
}
