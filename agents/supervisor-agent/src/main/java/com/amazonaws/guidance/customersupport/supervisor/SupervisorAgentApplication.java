package com.amazonaws.guidance.customersupport.supervisor;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.ImportRuntimeHints;

@SpringBootApplication
@ImportRuntimeHints(AgentCoreRuntimeHints.class)
public class SupervisorAgentApplication {

    static void main(String[] args) {
        SpringApplication.run(SupervisorAgentApplication.class, args);
    }
}
