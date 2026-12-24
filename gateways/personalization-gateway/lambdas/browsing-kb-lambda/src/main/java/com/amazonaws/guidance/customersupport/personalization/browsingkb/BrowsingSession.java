package com.amazonaws.guidance.customersupport.personalization.browsingkb;

/**
 * One browsing session retrieved from the Knowledge Base.
 *
 * @param text the chunk text describing the session
 * @param score the relevance score the vector search assigned to the chunk
 */
public record BrowsingSession(String text, double score) {
}
