package com.amazonaws.guidance.customersupport.frontend.chat;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ConversationIdTest {

    @Test
    void generatesASessionIdTheRuntimeWillAccept() {
        // The runtime answers 400 to anything shorter than 33 characters, and says nothing
        // about the session id when it does.
        assertThat(ConversationId.generate()).hasSizeGreaterThanOrEqualTo(ConversationId.MINIMUM_LENGTH);
    }

    @Test
    void generatesADifferentIdEachTime() {
        assertThat(ConversationId.generate()).isNotEqualTo(ConversationId.generate());
    }

}
