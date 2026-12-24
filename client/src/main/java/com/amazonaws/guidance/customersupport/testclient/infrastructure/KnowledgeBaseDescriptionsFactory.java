package com.amazonaws.guidance.customersupport.testclient.infrastructure;

/**
 * Opens a Knowledge Base reader for a region, so the runner does not build an SDK client itself
 * and can be exercised without credentials.
 */
@FunctionalInterface
public interface KnowledgeBaseDescriptionsFactory {

    /**
     * @param region the region the knowledge bases are deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    KnowledgeBaseDescriptions open(String region, String profile);
}
