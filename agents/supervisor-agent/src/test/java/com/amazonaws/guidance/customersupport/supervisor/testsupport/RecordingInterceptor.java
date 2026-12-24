package com.amazonaws.guidance.customersupport.supervisor.testsupport;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpRequest;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Answers HTTP calls in place of the network and records what was sent.
 *
 * <p>
 * It is registered on the {@link org.springframework.web.client.RestClient.Builder} handed to
 * {@code SubAgentToolSupport} rather than swapping the request factory, because the class
 * sets its own factory on the builder and would replace anything installed there. An
 * interceptor sees the request after the body has been serialised, so tests get the real URI,
 * headers, and JSON the production code would have put on the wire.
 */
public class RecordingInterceptor implements ClientHttpRequestInterceptor {

    /** One captured request. */
    public record Captured(URI uri, HttpHeaders headers, String body) {
    }

    private final List<Captured> captured = new ArrayList<>();

    private HttpStatusCode status = HttpStatusCode.valueOf(200);

    private String responseBody = "";

    private IOException transportFailure;

    /** Registers the response every intercepted call should answer with. */
    public RecordingInterceptor responding(HttpStatusCode status, String body) {
        this.status = status;
        this.responseBody = body;
        return this;
    }

    /** Makes every intercepted call fail the way an unreachable host would. */
    public RecordingInterceptor failingWith(IOException transportFailure) {
        this.transportFailure = transportFailure;
        return this;
    }

    /** @return every request that reached the interceptor, in order */
    public List<Captured> captured() {
        return List.copyOf(captured);
    }

    /** @return the only request that reached the interceptor */
    public Captured onlyRequest() {
        if (captured.size() != 1) {
            throw new AssertionError("Expected exactly one request but captured " + captured.size());
        }
        return captured.getFirst();
    }

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution)
            throws IOException {
        captured.add(new Captured(request.getURI(), HttpHeaders.readOnlyHttpHeaders(request.getHeaders()),
                new String(body, StandardCharsets.UTF_8)));
        if (transportFailure != null) {
            throw transportFailure;
        }
        var response = new MockClientHttpResponse(responseBody.getBytes(StandardCharsets.UTF_8), status);
        response.getHeaders().add(HttpHeaders.CONTENT_TYPE, "application/json");
        return response;
    }

}
