package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import org.springframework.stereotype.Component;

/**
 * Prints what the Knowledge Base check finds as it goes.
 *
 * <p>
 * The banner and verdict around these lines are {@link CheckReporter}'s. This class decides
 * nothing about pass or fail -- it renders what it is handed.
 */
@Component
public class KnowledgeBaseReporter {

    private final CheckReporter reporter;

    public KnowledgeBaseReporter(CheckReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param label how the check names this knowledge base
     * @param name the name the knowledge base carries in Bedrock
     * @param status its status
     */
    public void knowledgeBaseFound(String label, String name, String status) {
        reporter.line("  %s: %s - %s".formatted(label, name, status));
    }
}
