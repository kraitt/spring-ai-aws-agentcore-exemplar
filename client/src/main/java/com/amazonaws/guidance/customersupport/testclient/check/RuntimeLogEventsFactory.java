package com.amazonaws.guidance.customersupport.testclient.check;

/**
 * Opens a timestamped log reader for a region, so the runner does not build an SDK client itself
 * and can be exercised without credentials. The counterpart of {@link RuntimeLogsFactory} for
 * {@link RuntimeLogEvents}.
 */
@FunctionalInterface
public interface RuntimeLogEventsFactory {

    /**
     * @param region the region the runtime is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return a reader the caller must close
     */
    RuntimeLogEvents open(String region, String profile);
}
