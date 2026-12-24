package com.amazonaws.guidance.customersupport.testclient.setup;

import com.amazonaws.guidance.customersupport.testclient.config.TestUsersConfig.TestUser;
import org.junit.jupiter.api.Test;

import java.util.EnumMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SetupConfigTest {

    private static final TestUser USER = new TestUser("a@example.com", "cust001", "pw");

    /** @return every output the required-field list names, so validation passes */
    private static Map<StackOutput, String> completeOutputs() {
        var outputs = new EnumMap<StackOutput, String>(StackOutput.class);
        for (StackOutput output : StackOutput.values()) {
            if (output.required()) {
                outputs.put(output, "value-for-" + output.configKey());
            }
        }
        return outputs;
    }

    @Test
    void isCompleteOnceEveryRequiredOutputAndATestUserArePresent() {
        assertThat(SetupConfig.of("eu-west-1", completeOutputs()).withTestUser(USER).missingFields()).isEmpty();
    }

    @Test
    void doesNotRequireTheProductGatewaysTheDeploymentMayOmit() {
        var config = SetupConfig.of("eu-west-1", completeOutputs()).withTestUser(USER);

        assertThat(config.value(StackOutput.PRODUCT_RECOMMENDATION_SPONSORED_GATEWAY)).isEmpty();
        assertThat(config.value(StackOutput.PRODUCT_RECOMMENDATION_ORGANIC_GATEWAY)).isEmpty();
        assertThat(config.missingFields()).isEmpty();
    }

    @Test
    void namesEveryMissingRequiredOutputByItsConfigKey() {
        var outputs = completeOutputs();
        outputs.remove(StackOutput.MEMORY);
        outputs.remove(StackOutput.TROUBLESHOOTING_GATEWAY);

        assertThat(SetupConfig.of("eu-west-1", outputs).withTestUser(USER).missingFields())
                .containsExactlyInAnyOrder("troubleshooting_gateway_id", "memory_id");
    }

    @Test
    void treatsABlankOutputAsMissing() {
        var outputs = completeOutputs();
        outputs.put(StackOutput.MEMORY, "  ");

        assertThat(SetupConfig.of("eu-west-1", outputs).withTestUser(USER).missingFields())
                .containsExactly("memory_id");
    }

    @Test
    void reportsTheWholeTestUserAsMissingWhenNoneWasResolved() {
        assertThat(SetupConfig.of("eu-west-1", completeOutputs()).missingFields()).containsExactly("test_user");
    }

    @Test
    void reportsIndividualTestUserFieldsWhenOneIsBlank() {
        var config = SetupConfig.of("eu-west-1", completeOutputs())
                .withTestUser(new TestUser("a@example.com", "", "pw"));

        assertThat(config.missingFields()).containsExactly("test_user.customer_id");
    }

    @Test
    void reportsAMissingRegion() {
        assertThat(SetupConfig.of(null, completeOutputs()).withTestUser(USER).missingFields())
                .containsExactly("aws_region");
    }

    @Test
    void writesTheSnakeCaseDocumentTheChecksReadBack() {
        var outputs = new EnumMap<StackOutput, String>(StackOutput.class);
        outputs.put(StackOutput.SUPERVISOR_RUNTIME, "arn:supervisor");
        outputs.put(StackOutput.MEMORY, "mem-123");

        var document = SetupConfig.of("eu-west-1", outputs).withTestUser(USER).toDocument();

        assertThat(document).containsExactly(Map.entry("aws_region", "eu-west-1"),
                Map.entry("supervisor_runtime_arn", "arn:supervisor"), Map.entry("memory_id", "mem-123"),
                Map.entry("test_user",
                        Map.of("username", "a@example.com", "password", "pw", "customer_id", "cust001")));
    }

    @Test
    void omitsTheTestUserFromTheDocumentWhenNoneWasResolved() {
        assertThat(SetupConfig.of("eu-west-1", Map.of()).toDocument()).doesNotContainKey("test_user");
    }

    @Test
    void acceptsAnEmptyNonEnumMapOfOutputs() {
        assertThat(SetupConfig.of("eu-west-1", Map.of()).value(StackOutput.MEMORY)).isEmpty();
    }
}
