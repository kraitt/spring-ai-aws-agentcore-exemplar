package com.amazonaws.guidance.customersupport.frontend.testsupport;

import org.springframework.http.HttpStatusCode;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.io.InputStream;

/**
 * A mock response that remembers whether it was closed.
 *
 * <p>
 * {@code MockClientHttpResponse} closes its body but does not expose the fact, and a response
 * that is never closed holds its connection -- which is exactly the leak worth a test.
 */
public class RecordingClientHttpResponse extends MockClientHttpResponse {

    private boolean closed;

    public RecordingClientHttpResponse(byte[] body, HttpStatusCode statusCode) {
        super(body, statusCode);
    }

    public RecordingClientHttpResponse(InputStream body, HttpStatusCode statusCode) {
        super(body, statusCode);
    }

    /** @return whether {@code close()} has been called */
    public boolean isClosed() {
        return closed;
    }

    @Override
    public void close() {
        closed = true;
        super.close();
    }

}
