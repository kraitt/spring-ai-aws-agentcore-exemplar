package com.amazonaws.guidance.customersupport.testclient.report;

import com.amazonaws.guidance.customersupport.testclient.AgentScenario;

/**
 * One scenario's result for one customer.
 *
 * @param customerId the customer the scenario ran as
 * @param scenario the scenario that ran
 * @param passed whether it counted as a pass
 */
public record TestOutcome(String customerId, AgentScenario scenario, boolean passed) {
}
