package com.amazonaws.guidance.customersupport.testclient.infrastructure;

/**
 * Opens a Runtime reader for a region, so the runner does not build an SDK client itself and
 * can be exercised without credentials.
 */
@FunctionalInterface
public interface RuntimeDescriptionsFactory {

    /**
     * @param region the region the runtimes are deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    RuntimeDescriptions open(String region, String profile);
}
