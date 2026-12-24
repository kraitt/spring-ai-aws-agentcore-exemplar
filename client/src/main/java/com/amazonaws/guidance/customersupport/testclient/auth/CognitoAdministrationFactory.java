package com.amazonaws.guidance.customersupport.testclient.auth;

/**
 * Opens an administrator for a region, so the check does not build an SDK client itself and can
 * be exercised without credentials.
 */
@FunctionalInterface
public interface CognitoAdministrationFactory {

    /**
     * @param region the region the user pool is deployed in
     * @param profile the named credentials profile to use, null or blank for the default chain
     * @return an administrator the caller must close
     */
    CognitoAdministration open(String region, String profile);
}
