package com.amazonaws.guidance.customersupport.ordermanagement;

import com.amazonaws.guidance.customersupport.ordermanagement.tools.GatewayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ImportRuntimeHints;

@SpringBootApplication
@EnableConfigurationProperties(GatewayProperties.class)
@ImportRuntimeHints(AgentCoreRuntimeHints.class)
public class OrderManagementAgentApplication {

    static void main(String[] args) {
        SpringApplication.run(OrderManagementAgentApplication.class, args);
    }
}
