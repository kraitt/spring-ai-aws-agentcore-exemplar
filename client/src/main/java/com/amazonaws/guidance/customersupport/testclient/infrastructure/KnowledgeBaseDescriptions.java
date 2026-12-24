package com.amazonaws.guidance.customersupport.testclient.infrastructure;

import com.amazonaws.guidance.customersupport.testclient.check.ResourceLookupException;
import java.util.Optional;

/**
 * Describes a deployed Knowledge Base, so the validator need not know about the Bedrock Agent
 * SDK.
 *
 * <p>
 * A knowledge base that does not exist is an empty result rather than an exception, as in
 * {@link GatewayDescriptions}: the validator reports it as an issue alongside everything else
 * it found, which is a different outcome from a call that could not be made at all.
 */
public interface KnowledgeBaseDescriptions extends AutoCloseable {

    /**
     * @param knowledgeBaseId the knowledge base to describe
     * @return it, empty when no knowledge base has that id
     * @throws ResourceLookupException when it cannot be described
     */
    Optional<KnowledgeBase> describe(String knowledgeBaseId);

    /**
     * Releases whatever the reader holds. Declared to throw nothing, unlike
     * {@link AutoCloseable#close()}, so a caller need not handle a failure that only a
     * client-backed implementation could have; the default suits one that holds nothing.
     */
    @Override
    default void close() {
    }

    /**
     * @param name the knowledge base's own name, which the deployment chose and which the
     * check prints so a reader can tell it is looking at the base they think it is
     * @param status its status, {@code ACTIVE} on a healthy one
     */
    record KnowledgeBase(String name, String status) {
    }
}
