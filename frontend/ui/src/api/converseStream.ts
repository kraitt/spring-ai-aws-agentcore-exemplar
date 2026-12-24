/**
 * Reads the supervisor's response stream as typed events.
 *
 * The supervisor emits Bedrock Converse frames wrapped in server-sent events. The Java test
 * client had to learn three things about that wire format the hard way, and every one of them
 * applies here too:
 *
 *  1. A frame is `data:` followed by *optionally* one space. Spring's emitter omits the space;
 *     the SSE specification allows it and strips it. Both have to parse.
 *  2. A network chunk boundary can fall anywhere -- mid-frame, and mid-UTF-8-sequence.
 *  3. Blank lines separate frames and carry nothing.
 */

/** A frame the supervisor sent, decoded. */
export type ConverseEvent =
  | { type: 'messageStart' }
  | { type: 'delta'; text: string }
  | { type: 'contentBlockStop' }
  | {
      type: 'screenshot';
      url: string | null;
      width: number | null;
      height: number | null;
      dataUrl: string;
    }
  | { type: 'messageStop' }
  | { type: 'error'; message: string; errorType: string };

const FRAME_PREFIX = 'data:';

/**
 * Decodes a response body into events as they arrive.
 *
 * @param stream the response body
 * @yields each frame the supervisor sent, in order
 *
 * An absent `messageStop` is meaningful rather than an oversight: the supervisor closes a
 * failed stream with `contentBlockStop` and an error frame and deliberately sends no
 * `messageStop`, which is how it marks an answer incomplete without discarding the text it
 * already sent. Callers must treat "ended without messageStop" as a failure that keeps its
 * text.
 */
export async function* readConverseStream(
  stream: ReadableStream<Uint8Array>,
): AsyncGenerator<ConverseEvent> {
  const reader = stream.getReader();
  // `stream: true` is what holds back a partial multi-byte character until its remaining
  // bytes arrive in the next chunk, rather than emitting a replacement character.
  const decoder = new TextDecoder();
  let buffered = '';

  try {
    for (;;) {
      const { done, value } = await reader.read();
      if (done) {
        break;
      }
      buffered += decoder.decode(value, { stream: true });

      const lines = buffered.split('\n');
      // The last element is whatever followed the final newline: either empty, or the start
      // of a frame whose remainder has not arrived. Either way it is not ready to parse.
      buffered = lines.pop() ?? '';

      for (const line of lines) {
        const event = decodeLine(line);
        if (event) {
          yield event;
        }
      }
    }

    // A stream that ended without a trailing newline still has a whole frame in the buffer.
    buffered += decoder.decode();
    const last = decodeLine(buffered);
    if (last) {
      yield last;
    }
  } finally {
    reader.releaseLock();
  }
}

/**
 * @param line one line of the body, without its newline
 * @returns the event it carries, or null when it carries none
 */
function decodeLine(line: string): ConverseEvent | null {
  const trimmed = line.endsWith('\r') ? line.slice(0, -1) : line;
  if (!trimmed.startsWith(FRAME_PREFIX)) {
    // Blank separators, and any SSE comment or field the supervisor does not send.
    return null;
  }

  let payload = trimmed.slice(FRAME_PREFIX.length);
  // Exactly one leading space is the field delimiter and belongs to the framing. Any beyond
  // it are the payload's own.
  if (payload.startsWith(' ')) {
    payload = payload.slice(1);
  }
  if (payload.length === 0) {
    return null;
  }

  let frame: unknown;
  try {
    frame = JSON.parse(payload);
  } catch {
    // Skipped rather than thrown: one unreadable frame should not discard an answer that is
    // otherwise arriving perfectly well.
    return null;
  }
  return decodeFrame(frame);
}

/**
 * @param frame a parsed frame payload
 * @returns the event it represents, or null when it is not one this application acts on
 */
function decodeFrame(frame: unknown): ConverseEvent | null {
  if (typeof frame !== 'object' || frame === null) {
    return null;
  }
  const body = frame as Record<string, unknown>;

  // The error frame is the one shape that is not wrapped in an `event` envelope. Both fields
  // are required: the supervisor always sends them together.
  if (typeof body.error === 'string' && typeof body.error_type === 'string') {
    return { type: 'error', message: body.error, errorType: body.error_type };
  }

  const envelope = body.event;
  if (typeof envelope !== 'object' || envelope === null) {
    return null;
  }
  const named = envelope as Record<string, unknown>;

  if ('messageStart' in named) {
    return { type: 'messageStart' };
  }
  if ('contentBlockDelta' in named) {
    const text = textOf(named.contentBlockDelta);
    // A delta frame carrying no text says nothing. The supervisor filters empty deltas
    // already; this covers a shape it has not sent rather than one it has.
    return text ? { type: 'delta', text } : null;
  }
  if ('contentBlockStop' in named) {
    return { type: 'contentBlockStop' };
  }
  if ('screenshot' in named) {
    // Not a Converse frame. The supervisor's browser tool captures pages the model never
    // sees, and sends each one between the text block closing and the message stopping.
    return screenshotOf(named.screenshot);
  }
  if ('messageStop' in named) {
    return { type: 'messageStop' };
  }
  return null;
}

/**
 * @param block a `screenshot` frame body
 * @returns the event it carries, or null when it carries no image
 *
 * Only `dataUrl` is required. The rest is caption material, and a frame missing it is still
 * worth showing rather than dropping.
 */
function screenshotOf(block: unknown): ConverseEvent | null {
  if (typeof block !== 'object' || block === null) {
    return null;
  }
  const body = block as Record<string, unknown>;
  if (typeof body.dataUrl !== 'string' || body.dataUrl.length === 0) {
    return null;
  }
  return {
    type: 'screenshot',
    url: typeof body.url === 'string' ? body.url : null,
    width: typeof body.width === 'number' ? body.width : null,
    height: typeof body.height === 'number' ? body.height : null,
    dataUrl: body.dataUrl,
  };
}

/** @returns the text a `contentBlockDelta` body carries, or null when it carries none */
function textOf(block: unknown): string | null {
  if (typeof block !== 'object' || block === null) {
    return null;
  }
  const delta = (block as Record<string, unknown>).delta;
  if (typeof delta !== 'object' || delta === null) {
    return null;
  }
  const text = (delta as Record<string, unknown>).text;
  return typeof text === 'string' ? text : null;
}
