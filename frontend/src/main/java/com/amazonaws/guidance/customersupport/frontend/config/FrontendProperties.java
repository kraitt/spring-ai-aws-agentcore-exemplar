package com.amazonaws.guidance.customersupport.frontend.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param deploymentOutputs where to read the deployed stack outputs from. Defaults to the file
 * the deployment script writes into {@code scripts/}, so a checkout that has been deployed needs
 * no configuration at all
 */
@ConfigurationProperties(prefix = "frontend")
public record FrontendProperties(String deploymentOutputs) {

    public FrontendProperties {
        if (deploymentOutputs == null || deploymentOutputs.isBlank()) {
            deploymentOutputs = "../scripts/deployment-outputs.json";
        }
    }

}
