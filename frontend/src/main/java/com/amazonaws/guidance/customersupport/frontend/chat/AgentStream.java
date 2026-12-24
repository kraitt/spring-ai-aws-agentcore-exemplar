package com.amazonaws.guidance.customersupport.frontend.chat;

import org.springframework.http.client.ClientHttpResponse;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.io.OutputStream;

/**
 * Copies the runtime's response to the browser as it arrives.
 *
 * <p>
 * Nothing here parses, buffers or rewrites a frame: the bytes the runtime produced are the
 * bytes the browser receives. The supervisor already emits well-formed server-sent events, and
 * decoding them only to re-encode them would add a place for the two to disagree.
 *
 * <p>
 * The flush after each read is the entire point. Without it the servlet container decides when
 * to release what has been written, and the answer arrives in one piece at the end -- correct,
 * complete, and indistinguishable from the non-streaming implementation this replaced.
 */
public class AgentStream implements StreamingResponseBody {

    /**
     * Large enough that a long answer is not copied a handful of bytes at a time, small enough
     * that a single delta is not held back waiting for the buffer to fill. The read returns
     * whatever has arrived rather than waiting for a full buffer, so this bounds the copy
     * rather than the latency.
     */
    private static final int BUFFER_SIZE = 8192;

    private final ClientHttpResponse response;

    public AgentStream(ClientHttpResponse response) {
        this.response = response;
    }

    @Override
    public void writeTo(OutputStream output) throws IOException {
        try (response; var body = response.getBody()) {
            var buffer = new byte[BUFFER_SIZE];
            int read;
            while ((read = body.read(buffer)) != -1) {
                output.write(buffer, 0, read);
                output.flush();
            }
        }
    }

}
