package com.amazonaws.guidance.customersupport.frontend.memory;

import java.util.List;

/**
 * What one memory strategy has extracted about this customer.
 *
 * @param strategy the strategy's name, as the CDK stack named it
 * @param type the strategy type, as the service names it
 * @param namespace the namespace actually queried, with its placeholders filled in. Shown in
 * the panel because seeing {@code /facts/CUST001} beside the facts is what makes the namespace
 * structure legible rather than abstract
 * @param records what it holds, newest first, empty when it has extracted nothing yet
 */
public record StrategyRecords(String strategy, String type, String namespace, List<ExtractedRecord> records) {
}
