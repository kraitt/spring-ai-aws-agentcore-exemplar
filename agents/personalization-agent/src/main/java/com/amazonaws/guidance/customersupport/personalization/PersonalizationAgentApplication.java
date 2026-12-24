package com.amazonaws.guidance.customersupport.personalization;

import com.amazonaws.guidance.customersupport.personalization.tools.GatewayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ImportRuntimeHints;

@SpringBootApplication
@ImportRuntimeHints(AgentCoreRuntimeHints.class)
@EnableConfigurationProperties(GatewayProperties.class)
public class PersonalizationAgentApplication {

    static void main(String[] args) {
        SpringApplication.run(PersonalizationAgentApplication.class, args);
    }
}
