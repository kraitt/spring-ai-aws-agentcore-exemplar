package com.amazonaws.guidance.customersupport.productrecommendation.tools;

import io.modelcontextprotocol.client.McpSyncClient;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class GatewaySessionTest {

    @Test
    void closesEveryClient() {
        var sponsored = mock(McpSyncClient.class);
        var organic = mock(McpSyncClient.class);

        new GatewaySession(List.of(sponsored, organic), List.of()).close();

        verify(sponsored).close();
        verify(organic).close();
    }

    @Test
    void closesTheRemainingClientsWhenOneFails() {
        var sponsored = mock(McpSyncClient.class);
        var organic = mock(McpSyncClient.class);
        doThrow(new IllegalStateException("already gone")).when(sponsored).close();

        var session = new GatewaySession(List.of(sponsored, organic), List.of());

        assertThatThrownBy(session::close).isInstanceOf(IllegalStateException.class).hasMessage("already gone");
        // Without this the second connection would leak for the life of the container.
        verify(organic).close();
    }
}
