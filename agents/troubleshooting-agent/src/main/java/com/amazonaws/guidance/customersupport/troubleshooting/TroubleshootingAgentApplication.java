package com.amazonaws.guidance.customersupport.troubleshooting;

import com.amazonaws.guidance.customersupport.troubleshooting.tools.GatewayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ImportRuntimeHints;

@SpringBootApplication
@ImportRuntimeHints(AgentCoreRuntimeHints.class)
@EnableConfigurationProperties(GatewayProperties.class)
public class TroubleshootingAgentApplication {

    static void main(String[] args) {
        SpringApplication.run(TroubleshootingAgentApplication.class, args);
    }
}
