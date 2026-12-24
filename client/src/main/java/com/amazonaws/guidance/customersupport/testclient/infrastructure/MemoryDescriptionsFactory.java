package com.amazonaws.guidance.customersupport.testclient.infrastructure;

/**
 * Opens a Memory reader for a region, so the runner does not build an SDK client itself and can
 * be exercised without credentials.
 */
@FunctionalInterface
public interface MemoryDescriptionsFactory {

    /**
     * @param region the region the memory is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    MemoryDescriptions open(String region, String profile);
}
