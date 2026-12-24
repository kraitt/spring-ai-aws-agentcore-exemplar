package com.amazonaws.guidance.customersupport.supervisor.tools;

import org.junit.jupiter.api.Test;
import org.springaicommunity.agentcore.context.AgentCoreContext;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.http.HttpHeaders;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class AgentCoreToolContextTest {

    private static AgentCoreContext context() {
        var headers = new HttpHeaders();
        headers.add("Authorization", "Bearer token");
        return new AgentCoreContext(headers);
    }

    @Test
    void readsBackTheContextItWrote() {
        var context = context();

        var round = AgentCoreToolContext.from(new ToolContext(AgentCoreToolContext.of(context)));

        assertThat(round).containsSame(context);
    }

    @Test
    void writesTheContextUnderASingleEntry() {
        assertThat(AgentCoreToolContext.of(context())).hasSize(1);
    }

    @Test
    void resolvesNothingFromANullToolContext() {
        assertThat(AgentCoreToolContext.from(null)).isEmpty();
    }

    @Test
    void resolvesNothingWhenTheChatRequestCarriedNoContext() {
        assertThat(AgentCoreToolContext.from(new ToolContext(Map.of()))).isEmpty();
    }

    @Test
    void resolvesNothingWhenSomethingElseIsFiledUnderTheKey() {
        var key = AgentCoreToolContext.of(context()).keySet().iterator().next();

        assertThat(AgentCoreToolContext.from(new ToolContext(Map.of(key, "not a context")))).isEmpty();
    }

}
