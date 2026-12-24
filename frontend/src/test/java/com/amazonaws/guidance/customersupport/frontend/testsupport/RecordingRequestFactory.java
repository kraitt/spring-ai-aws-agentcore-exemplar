package com.amazonaws.guidance.customersupport.frontend.testsupport;

import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.ClientHttpRequest;
import org.springframework.http.client.ClientHttpRequestFactory;
import org.springframework.http.client.ClientHttpResponse;
import org.springframework.mock.http.client.MockClientHttpRequest;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.net.URI;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/**
 * Request factory stand-in that records what was sent and answers with responses the test
 * queued.
 *
 * <p>
 * The queue is what lets a test drive the retry path: the first call can be made to answer 401
 * and the second to succeed, and the recorded requests then show whether the retry carried the
 * refreshed token.
 */
public class RecordingRequestFactory implements ClientHttpRequestFactory {

    private final List<MockClientHttpRequest> requests = new ArrayList<>();

    private final Deque<ClientHttpResponse> responses = new ArrayDeque<>();

    /**
     * Queues the responses to answer with, in order. The last one is repeated if the factory is
     * called more times than there are responses.
     */
    public RecordingRequestFactory answeringWith(ClientHttpResponse... queued) {
        responses.clear();
        responses.addAll(List.of(queued));
        return this;
    }

    /** @return the last request sent */
    public MockClientHttpRequest lastRequest() {
        return requests.getLast();
    }

    /** @return every request sent, in order */
    public List<MockClientHttpRequest> requests() {
        return List.copyOf(requests);
    }

    /** @return how many requests were sent */
    public int requestCount() {
        return requests.size();
    }

    @Override
    public ClientHttpRequest createRequest(URI uri, HttpMethod httpMethod) {
        var request = new MockClientHttpRequest(httpMethod, uri);
        request.setResponse(responses.size() > 1 ? responses.poll() : nextResponse());
        requests.add(request);
        return request;
    }

    private ClientHttpResponse nextResponse() {
        var only = responses.peek();
        return only == null ? new MockClientHttpResponse(new byte[0], HttpStatus.OK) : only;
    }

}
