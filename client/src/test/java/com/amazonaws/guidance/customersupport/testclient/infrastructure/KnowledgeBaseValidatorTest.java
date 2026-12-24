package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.CheckReporter;
import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import com.amazonaws.guidance.customersupport.testclient.infrastructure.KnowledgeBaseDescriptions.KnowledgeBase;
import com.amazonaws.guidance.customersupport.testclient.setup.SetupConfig;
import com.amazonaws.guidance.customersupport.testclient.setup.StackOutput;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeBaseValidatorTest {

    private final ByteArrayOutputStream console = new ByteArrayOutputStream();

    private final KnowledgeBaseValidator validator = new KnowledgeBaseValidator(
            new KnowledgeBaseReporter(new CheckReporter(new PrintStream(console, true, StandardCharsets.UTF_8))));

    private String output() {
        return console.toString(StandardCharsets.UTF_8);
    }

    /** @return the id the configuration gives a knowledge base, so a fake reader can key on it */
    private static String idOf(ExpectedKnowledgeBase knowledgeBase) {
        return "kb-" + knowledgeBase.name().toLowerCase();
    }

    /** @return a configuration naming both knowledge bases, as a complete setup run leaves it */
    private static SetupConfig bothKnowledgeBases() {
        var outputs = new EnumMap<StackOutput, String>(StackOutput.class);
        for (ExpectedKnowledgeBase knowledgeBase : ExpectedKnowledgeBase.values()) {
            outputs.put(knowledgeBase.output(), idOf(knowledgeBase));
        }
        return SetupConfig.of("eu-west-1", outputs);
    }

    /** @return a reader answering as a healthy deployment would */
    private static KnowledgeBaseDescriptions healthy() {
        return describing(id -> Optional.of(new KnowledgeBase(id + "-name", "ACTIVE")));
    }

    private static KnowledgeBaseDescriptions describing(Function<String, Optional<KnowledgeBase>> knowledgeBases) {
        return knowledgeBases::apply;
    }

    /** @return a reader answering as a healthy deployment would, the named base aside */
    private static KnowledgeBaseDescriptions healthyExcept(ExpectedKnowledgeBase knowledgeBase,
            Function<String, Optional<KnowledgeBase>> answer) {
        return describing(id -> idOf(knowledgeBase).equals(id) ? answer.apply(id)
                : Optional.of(new KnowledgeBase(id + "-name", "ACTIVE")));
    }

    @Test
    void passesADeploymentWhereBothKnowledgeBasesAreActive() {
        var issues = validator.validate(healthy(), bothKnowledgeBases());

        assertThat(issues).isEmpty();
        assertThat(output()).contains("  Personalization: kb-personalization-name - ACTIVE")
            .contains("  Troubleshooting: kb-troubleshooting-name - ACTIVE");
    }

    @Test
    void failsAKnowledgeBaseThatIsNotActive() {
        var creating = healthyExcept(ExpectedKnowledgeBase.PERSONALIZATION,
                id -> Optional.of(new KnowledgeBase("customer-support-kb", "CREATING")));

        var issues = validator.validate(creating, bothKnowledgeBases());

        assertThat(issues).containsExactly("Personalization Knowledge Base is not ACTIVE: CREATING");
        // Reported either way: the reader needs to see what state it is actually in.
        assertThat(output()).contains("  Personalization: customer-support-kb - CREATING");
    }

    @Test
    void failsAKnowledgeBaseThatDoesNotExist() {
        var absent = healthyExcept(ExpectedKnowledgeBase.TROUBLESHOOTING, id -> Optional.empty());

        assertThat(validator.validate(absent, bothKnowledgeBases()))
            .containsExactly("Troubleshooting Knowledge Base not found: " + idOf(ExpectedKnowledgeBase.TROUBLESHOOTING));
    }

    @Test
    void reportsAKnowledgeBaseThatCouldNotBeDescribed() {
        var failing = healthyExcept(ExpectedKnowledgeBase.PERSONALIZATION, id -> {
            throw new ResourceLookupException("User is not authorized to perform: bedrock:GetKnowledgeBase");
        });

        assertThat(validator.validate(failing, bothKnowledgeBases())).containsExactly(
                "Failed to check Personalization Knowledge Base: "
                        + "User is not authorized to perform: bedrock:GetKnowledgeBase");
    }

    @Test
    void failsWhenTheConfigurationNamesNoKnowledgeBaseAtAll() {
        var issues = validator.validate(healthy(), SetupConfig.of("eu-west-1", Map.of()));

        assertThat(issues).containsExactly("Personalization Knowledge Base ID not found in configuration",
                "Troubleshooting Knowledge Base ID not found in configuration");
        assertThat(output()).isEmpty();
    }

    @Test
    void checksTheTroubleshootingBaseAfterThePersonalizationOneFails() {
        var oneBroken = healthyExcept(ExpectedKnowledgeBase.PERSONALIZATION, id -> Optional.empty());

        var issues = validator.validate(oneBroken, bothKnowledgeBases());

        assertThat(issues)
            .containsExactly("Personalization Knowledge Base not found: " + idOf(ExpectedKnowledgeBase.PERSONALIZATION));
        assertThat(output()).contains("  Troubleshooting: kb-troubleshooting-name - ACTIVE");
    }

    @Test
    void readsEachKnowledgeBaseFromItsOwnConfigurationField() {
        var described = new ArrayList<String>();
        var recording = describing(id -> {
            described.add(id);
            return Optional.of(new KnowledgeBase(id + "-name", "ACTIVE"));
        });

        validator.validate(recording, bothKnowledgeBases());

        // The personalization base is the one written as plain kb_id, which is the easy field
        // to get wrong.
        assertThat(described).containsExactly(idOf(ExpectedKnowledgeBase.PERSONALIZATION),
                idOf(ExpectedKnowledgeBase.TROUBLESHOOTING));
        assertThat(ExpectedKnowledgeBase.PERSONALIZATION.output().configKey()).isEqualTo("kb_id");
        assertThat(ExpectedKnowledgeBase.TROUBLESHOOTING.output().configKey()).isEqualTo("troubleshooting_kb_id");
    }
}
