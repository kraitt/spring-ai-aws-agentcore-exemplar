package com.amazonaws.guidance.customersupport.testclient.users;

/**
 * Opens a customer administrator for a region, so the mode does not build an SDK client itself
 * and can be exercised without credentials.
 */
@FunctionalInterface
public interface CustomerAdministrationFactory {

    /**
     * @param region the region the user pool is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return an administrator the caller must close
     */
    CustomerAdministration open(String region, String profile);
}
