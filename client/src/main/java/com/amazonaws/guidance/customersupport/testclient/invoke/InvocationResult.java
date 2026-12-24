package com.amazonaws.guidance.customersupport.testclient.invoke;

import java.util.Set;

/**
 * What one invocation produced.
 *
 * @param text everything the agent said, joined across frames
 * @param finalResult the raw {@code AgentResult} frame when the runtime emitted one, else
 * {@code null}. No runtime in this deployment currently emits one; kept so that a runtime that
 * does is not silently ignored
 * @param toolsCalled the distinct tool names seen. Always empty against the current Java
 * supervisor, which returns no tool metadata
 */
public record InvocationResult(String text, String finalResult, Set<String> toolsCalled) {
}
