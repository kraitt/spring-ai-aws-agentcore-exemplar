package com.amazonaws.guidance.customersupport.testclient;

import com.amazonaws.guidance.customersupport.testclient.delegation.ExpectedDelegation;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentScenarioTest {

    @Test
    void carriesAKeyAPromptAndALabelForEachScenario() {
        assertThat(AgentScenario.ORDER.key()).isEqualTo("order");
        assertThat(AgentScenario.ORDER.displayName()).isEqualTo("Order Management Agent");
        assertThat(AgentScenario.ORDER.prompt()).isEqualTo("What is the status of my recent orders?");
        assertThat(AgentScenario.ORDER.emoji()).isNotEmpty();
    }

    @Test
    void keepsTheTroubleshootingPromptAsItStands() {
        // The troubleshooting scenario currently carries the order scenario's prompt. Changing
        // it changes which sub-agent the supervisor should reach for, so it is pinned here
        // rather than fixed in passing.
        assertThat(AgentScenario.TROUBLESHOOTING.prompt()).isEqualTo(AgentScenario.ORDER.prompt());
    }

    @Test
    void asksTheBrowserScenarioWhatTheDelegationCheckAsks() {
        // The scenario and --verify-delegation-browser are only comparable when they ask the
        // same question, and the prompt has to name a web address at all for the supervisor to
        // reach for captureWebPage.
        assertThat(AgentScenario.BROWSER.prompt()).isEqualTo(ExpectedDelegation.BROWSER.query())
                .contains("https://");
        assertThat(AgentScenario.BROWSER.displayName()).isEqualTo("Browser Agent");
    }

    @Test
    void resolvesScenariosByTheirCommandLineKey() {
        assertThat(AgentScenario.fromKey("browser")).isEqualTo(AgentScenario.BROWSER);
        assertThat(AgentScenario.fromKey("multi")).isEqualTo(AgentScenario.MULTI);
        assertThatThrownBy(() -> AgentScenario.fromKey("nope"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("nope")
                .hasMessageContaining("personalization");
    }
}
