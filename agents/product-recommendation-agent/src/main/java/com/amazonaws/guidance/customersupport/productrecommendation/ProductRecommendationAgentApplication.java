package com.amazonaws.guidance.customersupport.productrecommendation;

import com.amazonaws.guidance.customersupport.productrecommendation.tools.GatewayProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.ImportRuntimeHints;

@SpringBootApplication
@ImportRuntimeHints(AgentCoreRuntimeHints.class)
@EnableConfigurationProperties(GatewayProperties.class)
public class ProductRecommendationAgentApplication {

    static void main(String[] args) {
        SpringApplication.run(ProductRecommendationAgentApplication.class, args);
    }
}
