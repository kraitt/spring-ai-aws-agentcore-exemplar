package com.amazonaws.guidance.customersupport.frontend.chat;

import com.amazonaws.guidance.customersupport.frontend.testsupport.RecordingClientHttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.mock.http.client.MockClientHttpResponse;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

class AgentStreamTest {

    /**
     * The test this class exists for. An implementation that drains the runtime's body before
     * writing produces exactly the same final bytes and passes every other test here -- and
     * destroys the only property streaming provides. It cannot pass this one: the source
     * refuses to yield its second chunk until the first has reached the output.
     */
    @Test
    void writesEachChunkBeforeTheSourceHasFinished() throws IOException {
        var firstChunkSeen = new CountDownLatch(1);
        var source = new WithholdingInputStream(firstChunkSeen, "alpha", "beta");
        var written = new ByteArrayOutputStream();
        var flushes = new AtomicInteger();
        var output = new FilterOutputStream(written) {
            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                out.write(bytes, offset, length);
                firstChunkSeen.countDown();
            }

            @Override
            public void flush() throws IOException {
                out.flush();
                flushes.incrementAndGet();
            }
        };

        new AgentStream(new MockClientHttpResponse(source, HttpStatus.OK)).writeTo(output);

        assertThat(source.withheldChunkWasReleased()).isTrue();
        assertThat(written.toString(UTF_8)).isEqualTo("alphabeta");
        assertThat(flushes.get()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void copiesTheBodyThroughUntouched() throws IOException {
        var frames = """
                data: {"event":{"messageStart":{"role":"assistant"}}}

                data: {"event":{"contentBlockDelta":{"contentBlockIndex":0,"delta":{"text":"hi"}}}}

                """;
        var written = new ByteArrayOutputStream();

        new AgentStream(new MockClientHttpResponse(frames.getBytes(UTF_8), HttpStatus.OK)).writeTo(written);

        assertThat(written.toString(UTF_8)).isEqualTo(frames);
    }

    @Test
    void closesTheRuntimeResponseWhenTheStreamEnds() throws IOException {
        // A leaked response holds its connection, and enough of them exhaust the pool.
        var response = new RecordingClientHttpResponse("data: {}\n\n".getBytes(UTF_8), HttpStatus.OK);

        new AgentStream(response).writeTo(OutputStream.nullOutputStream());

        assertThat(response.isClosed()).isTrue();
    }

    @Test
    void closesTheRuntimeResponseWhenTheBrowserGoesAway() {
        var response = new RecordingClientHttpResponse("data: {}\n\n".getBytes(UTF_8), HttpStatus.OK);
        // What a closed browser tab looks like from here: the servlet output stream fails.
        OutputStream broken = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("Broken pipe");
            }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                throw new IOException("Broken pipe");
            }
        };

        try {
            new AgentStream(response).writeTo(broken);
        }
        catch (IOException expected) {
            // The container handles this; what matters is that the response was released.
        }

        assertThat(response.isClosed()).isTrue();
    }

    /**
     * Hands out its chunks in order, but refuses to produce anything after the first until the
     * latch opens. A caller that writes as it reads opens the latch itself; one that reads to
     * the end first waits here until the timeout and fails.
     */
    private static final class WithholdingInputStream extends InputStream {

        private final CountDownLatch firstChunkSeen;

        private final Deque<byte[]> pending;

        private ByteArrayInputStream current;

        private boolean released;

        private WithholdingInputStream(CountDownLatch firstChunkSeen, String... chunks) {
            this.firstChunkSeen = firstChunkSeen;
            this.pending = new ArrayDeque<>(List.of(chunks).stream().map(chunk -> chunk.getBytes(UTF_8)).toList());
            this.current = new ByteArrayInputStream(pending.poll());
        }

        boolean withheldChunkWasReleased() {
            return released;
        }

        @Override
        public int read(byte[] target, int offset, int length) throws IOException {
            var read = current.read(target, offset, length);
            if (read != -1) {
                return read;
            }
            if (pending.isEmpty()) {
                return -1;
            }
            if (!released) {
                try {
                    if (!firstChunkSeen.await(2, TimeUnit.SECONDS)) {
                        throw new IOException("The first chunk never reached the output: the copy is buffering");
                    }
                }
                catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IOException(ex);
                }
                released = true;
            }
            current = new ByteArrayInputStream(pending.poll());
            return current.read(target, offset, length);
        }

        @Override
        public int read() {
            throw new UnsupportedOperationException("AgentStream reads into a buffer");
        }

    }

}
