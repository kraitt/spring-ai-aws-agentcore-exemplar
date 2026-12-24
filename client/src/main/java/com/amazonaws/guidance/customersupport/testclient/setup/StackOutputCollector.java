package com.amazonaws.guidance.customersupport.testclient.setup;

import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Queries every stack named in {@link StackOutput} and folds their outputs into one
 * configuration.
 *
 * <p>
 * A stack that cannot be read is reported and skipped rather than fatal: a half-deployed
 * environment should still produce a summary naming what is missing, which is far more useful
 * than the first stack's error on its own.
 */
@Component
public class StackOutputCollector {

    private final SetupReporter reporter;

    public StackOutputCollector(SetupReporter reporter) {
        this.reporter = reporter;
    }

    /**
     * @param source the stack reader to query through
     * @param region the region being set up, recorded in the result
     * @return the collected configuration, without a test user
     */
    public SetupConfig collect(StackOutputSource source, String region) {
        reporter.collectionStarting();

        var collected = new EnumMap<StackOutput, String>(StackOutput.class);
        byStack().forEach((stackName, wanted) -> {
            Map<String, String> outputs;
            try {
                outputs = source.outputsFor(stackName);
            }
            catch (SetupException ex) {
                reporter.stackUnavailable(stackName, ex.getMessage());
                return;
            }
            for (StackOutput output : wanted) {
                var value = outputs.get(output.outputKey());
                if (value != null && !value.isBlank()) {
                    collected.put(output, value);
                    reporter.outputFound(output, value);
                }
            }
        });

        return SetupConfig.of(region, collected);
    }

    /**
     * @return the outputs wanted from each stack, so each stack is described once however
     * many of its outputs the configuration needs
     */
    private static Map<String, List<StackOutput>> byStack() {
        var grouped = new LinkedHashMap<String, List<StackOutput>>();
        for (StackOutput output : StackOutput.values()) {
            grouped.computeIfAbsent(output.stackName(), name -> new ArrayList<>()).add(output);
        }
        return grouped;
    }
}
