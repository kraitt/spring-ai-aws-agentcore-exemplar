package com.amazonaws.guidance.customersupport.testclient.invoke;

import java.util.List;

/**
 * Callbacks the {@link InvocationEventParser} raises as it walks a response body.
 *
 * <p>
 * Parsing is kept behind this interface rather than printing directly so the parser -- the
 * one component here with real logic -- can be tested without capturing stdout. Every method
 * is a no-op by default, so an implementation states only what it cares about.
 */
public interface InvocationEventListener {

    /** @param data one server-sent event frame, with its {@code data: } prefix removed */
    default void onSseFrame(String data) {
    }

    /** @param line one line of a body that is not server-sent events */
    default void onNonSseLine(String line) {
    }

    /**
     * One piece of assistant text, as the model produced it.
     * <p>
     * Raised per delta frame so a consumer can show the answer being written. The same text
     * arrives again, whole, through {@link #onText} when the block closes -- a consumer that
     * renders both must render only one of them.
     * @param delta the text this frame carried, never empty
     */
    default void onTextDelta(String delta) {
    }

    /** @param text a completed block of assistant text */
    default void onText(String text) {
    }

    /**
     * @param toolName the tool the model invoked
     * @param query the tool's input, truncated for display
     */
    default void onToolUse(String toolName, String query) {
    }

    /**
     * @param toolName the tool the result belongs to, or {@code unknown} when the result
     * could not be correlated to a call
     * @param status the status the runtime reported
     * @param resultText the result body, truncated for display
     */
    default void onToolResult(String toolName, String status, String resultText) {
    }

    /**
     * A page the supervisor's browser tool captured, sent alongside the answer rather than
     * inside it.
     * <p>
     * The image never passes through the model, so it arrives on its own frame after the text
     * block has closed. A listener that does not care about pictures ignores it, which is why
     * this is a default no-op like the rest.
     * @param url the address that was loaded, or null when the frame did not say
     * @param width the viewport width the capture was taken at, or null
     * @param height the viewport height the capture was taken at, or null
     * @param dataUrl the image as {@code data:image/png;base64,...}
     */
    default void onScreenshot(String url, Integer width, Integer height, String dataUrl) {
    }

    /** @param stopReason why the model stopped, e.g. {@code end_turn} */
    default void onMessageStop(String stopReason) {
    }

    /**
     * A frame that could not be parsed.
     * <p>
     * Surfaced rather than swallowed, which keeps a malformed frame from vanishing silently.
     * @param line the offending line
     * @param cause why it could not be read
     */
    default void onMalformedFrame(String line, Exception cause) {
    }

    /**
     * @param delegates the listeners to notify, in order
     * @return a listener that fans every callback out to {@code delegates}
     */
    static InvocationEventListener composite(InvocationEventListener... delegates) {
        List<InvocationEventListener> all = List.of(delegates);
        return new InvocationEventListener() {
            @Override
            public void onSseFrame(String data) {
                all.forEach(delegate -> delegate.onSseFrame(data));
            }

            @Override
            public void onNonSseLine(String line) {
                all.forEach(delegate -> delegate.onNonSseLine(line));
            }

            @Override
            public void onTextDelta(String delta) {
                all.forEach(delegate -> delegate.onTextDelta(delta));
            }

            @Override
            public void onText(String text) {
                all.forEach(delegate -> delegate.onText(text));
            }

            @Override
            public void onToolUse(String toolName, String query) {
                all.forEach(delegate -> delegate.onToolUse(toolName, query));
            }

            @Override
            public void onToolResult(String toolName, String status, String resultText) {
                all.forEach(delegate -> delegate.onToolResult(toolName, status, resultText));
            }

            @Override
            public void onScreenshot(String url, Integer width, Integer height, String dataUrl) {
                all.forEach(delegate -> delegate.onScreenshot(url, width, height, dataUrl));
            }

            @Override
            public void onMessageStop(String stopReason) {
                all.forEach(delegate -> delegate.onMessageStop(stopReason));
            }

            @Override
            public void onMalformedFrame(String line, Exception cause) {
                all.forEach(delegate -> delegate.onMalformedFrame(line, cause));
            }
        };
    }
}
