package com.amazonaws.guidance.customersupport.frontend.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class DeploymentOutputsLoaderTest {

    private final DeploymentOutputsLoader loader = new DeploymentOutputsLoader(new ObjectMapper());

    @Test
    void readsTheDeployedValues(@TempDir Path directory) throws IOException {
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{"CustomerSupportAssistantStack":{
                  "supervisorRuntimeArn":"arn:aws:bedrock-agentcore:eu-west-1:1:runtime/s-1",
                  "userPoolClientId":"client-1"}}}""");

        var outputs = loader.load(file);

        assertThat(outputs.region()).isEqualTo("eu-west-1");
        assertThat(outputs.userPoolClientId()).isEqualTo("client-1");
        assertThat(outputs.supervisorRuntimeArn()).isEqualTo("arn:aws:bedrock-agentcore:eu-west-1:1:runtime/s-1");
    }

    @Test
    void ignoresTheOutputsOfOtherStacks(@TempDir Path directory) throws IOException {
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{
                  "KnowledgeBaseStack":{"personalizationKnowledgeBaseId":"KB1"},
                  "CustomerSupportAssistantStack":{
                    "supervisorRuntimeArn":"arn:1","userPoolClientId":"client-1","memoryId":"m-1"}}}""");

        assertThat(loader.load(file).supervisorRuntimeArn()).isEqualTo("arn:1");
    }

    @Test
    void namesTheFileWhenItIsAbsent(@TempDir Path directory) {
        assertThatThrownBy(() -> loader.load(directory.resolve("absent.json")))
                .isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("absent.json");
    }

    @Test
    void namesTheFileWhenItCannotBeParsed(@TempDir Path directory) throws IOException {
        var file = write(directory, "{not json");

        assertThatThrownBy(() -> loader.load(file)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("deployment-outputs.json");
    }

    @Test
    void namesTheKeyWhenItIsAbsent(@TempDir Path directory) throws IOException {
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{"CustomerSupportAssistantStack":{"userPoolClientId":"client-1"}}}""");

        assertThatThrownBy(() -> loader.load(file)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("supervisorRuntimeArn");
    }

    @Test
    void treatsABlankValueAsAbsent(@TempDir Path directory) throws IOException {
        // What a half-finished deployment leaves behind. Accepting it defers the failure to an
        // unexplained 404 from the runtime.
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{"CustomerSupportAssistantStack":{
                  "supervisorRuntimeArn":"arn:1","userPoolClientId":"  "}}}""");

        assertThatThrownBy(() -> loader.load(file)).isInstanceOf(ConfigurationException.class)
                .hasMessageContaining("userPoolClientId");
    }

    @Test
    void readsTheMemoryTheStackDeployed(@TempDir Path directory) throws IOException {
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{"CustomerSupportAssistantStack":{
                  "supervisorRuntimeArn":"arn:1","userPoolClientId":"client-1","memoryId":"memory-1"}}}""");

        assertThat(loader.load(file).memoryId()).contains("memory-1");
    }

    /**
     * Unlike the other three, this one is optional. The application signs a customer in and
     * holds a conversation without it -- only the memory panel needs it, and that reports its
     * own absence. Requiring it here would stop a deployment without memory from starting at
     * all, which is a much larger failure than the one being guarded against.
     */
    @Test
    void treatsAnAbsentMemoryIdAsMemoryNotBeingDeployed(@TempDir Path directory) throws IOException {
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{"CustomerSupportAssistantStack":{
                  "supervisorRuntimeArn":"arn:1","userPoolClientId":"client-1"}}}""");

        assertThat(loader.load(file).memoryId()).isEmpty();
    }

    @Test
    void treatsABlankMemoryIdAsAbsent(@TempDir Path directory) throws IOException {
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{"CustomerSupportAssistantStack":{
                  "supervisorRuntimeArn":"arn:1","userPoolClientId":"client-1","memoryId":"  "}}}""");

        assertThat(loader.load(file).memoryId()).isEmpty();
    }

    @Test
    void readsTheModelsTheAgentsWereDeployedWith(@TempDir Path directory) throws IOException {
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{"CustomerSupportAssistantStack":{
                  "supervisorRuntimeArn":"arn:1","userPoolClientId":"client-1",
                  "supervisorModelId":"model-s","agentModelId":"model-a"}}}""");

        var outputs = loader.load(file);

        assertThat(outputs.supervisorModelId()).contains("model-s");
        assertThat(outputs.agentModelId()).contains("model-a");
    }

    /** An outputs file written before the models were recorded must still start the application. */
    @Test
    void startsWithoutTheModels(@TempDir Path directory) throws IOException {
        var file = write(directory, """
                {"region":"eu-west-1","stacks":{"CustomerSupportAssistantStack":{
                  "supervisorRuntimeArn":"arn:1","userPoolClientId":"client-1","agentModelId":""}}}""");

        var outputs = loader.load(file);

        assertThat(outputs.supervisorModelId()).isEmpty();
        assertThat(outputs.agentModelId()).isEmpty();
    }

    private static Path write(Path directory, String content) throws IOException {
        var file = directory.resolve("deployment-outputs.json");
        Files.writeString(file, content);
        return file;
    }

}
