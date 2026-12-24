import { describe, expect, it } from 'bun:test';
import { readConverseStream, type ConverseEvent } from './converseStream';

const encoder = new TextEncoder();

const streamOf = (...chunks: (string | Uint8Array)[]): ReadableStream<Uint8Array> =>
  new ReadableStream<Uint8Array>({
    start(controller) {
      for (const chunk of chunks) {
        controller.enqueue(typeof chunk === 'string' ? encoder.encode(chunk) : chunk);
      }
      controller.close();
    },
  });

const collect = async (stream: ReadableStream<Uint8Array>): Promise<ConverseEvent[]> => {
  const events: ConverseEvent[] = [];
  for await (const event of readConverseStream(stream)) {
    events.push(event);
  }
  return events;
};

const delta = (text: string) =>
  JSON.stringify({ event: { contentBlockDelta: { contentBlockIndex: 0, delta: { text } } } });

const screenshotFrame = (body: Record<string, unknown>) => JSON.stringify({ event: { screenshot: body } });

describe('readConverseStream', () => {
  it('reads a frame whether or not a space follows the colon', async () => {
    // Spring's emitter omits the space; the SSE specification allows and strips it.
    expect(await collect(streamOf(`data:${delta('hi')}\n\n`))).toEqual([{ type: 'delta', text: 'hi' }]);
    expect(await collect(streamOf(`data: ${delta('hi')}\n\n`))).toEqual([{ type: 'delta', text: 'hi' }]);
  });

  it('keeps the whitespace that belongs to the answer', async () => {
    // Deltas arrive split mid-sentence, so the leading and trailing spaces in a chunk are
    // load-bearing: trimming them would run words together in the assembled answer.
    expect(await collect(streamOf(`data: ${delta(' on its way ')}\n\n`))).toEqual([
      { type: 'delta', text: ' on its way ' },
    ]);
  });

  it('reassembles a frame split across chunks', async () => {
    const frame = delta('split across the boundary');
    const half = Math.floor(frame.length / 2);

    expect(await collect(streamOf(`data: ${frame.slice(0, half)}`, `${frame.slice(half)}\n\n`))).toEqual([
      { type: 'delta', text: 'split across the boundary' },
    ]);
  });

  it('reassembles a multi-byte character split across chunks', async () => {
    // The failure this prevents is a replacement character appearing mid-answer.
    const bytes = encoder.encode(`data: ${delta('→ shipped')}\n\n`);
    const arrowStart = bytes.indexOf(0xe2);

    expect(
      await collect(streamOf(bytes.slice(0, arrowStart + 1), bytes.slice(arrowStart + 1))),
    ).toEqual([{ type: 'delta', text: '→ shipped' }]);
  });

  it('reads a whole turn', async () => {
    const events = await collect(
      streamOf(
        'data: {"event":{"messageStart":{"role":"assistant"}}}\n\n',
        `data: ${delta('Your order ')}\n\n`,
        `data: ${delta('is on its way.')}\n\n`,
        'data: {"event":{"contentBlockStop":{"contentBlockIndex":0}}}\n\n',
        'data: {"event":{"messageStop":{"stopReason":"end_turn"}}}\n\n',
      ),
    );

    expect(events).toEqual([
      { type: 'messageStart' },
      { type: 'delta', text: 'Your order ' },
      { type: 'delta', text: 'is on its way.' },
      { type: 'contentBlockStop' },
      { type: 'messageStop' },
    ]);
  });

  it('reads an error frame that arrives with no messageStop', async () => {
    // The supervisor closes a failed stream this way on purpose: contentBlockStop flushes the
    // text already sent, and the missing messageStop is what marks the answer incomplete.
    const events = await collect(
      streamOf(
        `data: ${delta('I checked your ')}\n\n`,
        'data: {"event":{"contentBlockStop":{"contentBlockIndex":0}}}\n\n',
        'data: {"error":"connection reset","error_type":"IllegalStateException"}\n\n',
      ),
    );

    expect(events).toEqual([
      { type: 'delta', text: 'I checked your ' },
      { type: 'contentBlockStop' },
      { type: 'error', message: 'connection reset', errorType: 'IllegalStateException' },
    ]);
  });

  it('skips a malformed payload rather than ending the stream', async () => {
    const events = await collect(
      streamOf('data: {not json\n\n', 'data: {"event":{"messageStop":{"stopReason":"end_turn"}}}\n\n'),
    );

    expect(events).toEqual([{ type: 'messageStop' }]);
  });

  it('reads a final frame that arrived without a trailing newline', async () => {
    expect(await collect(streamOf(`data: ${delta('truncated')}`))).toEqual([
      { type: 'delta', text: 'truncated' },
    ]);
  });

  it('ignores blank separators and empty deltas', async () => {
    const events = await collect(
      streamOf('\n', 'data: \n\n', `data: ${delta('')}\n\n`, `data: ${delta('real')}\n\n`),
    );

    expect(events).toEqual([{ type: 'delta', text: 'real' }]);
  });

  it('tolerates carriage returns', async () => {
    expect(await collect(streamOf(`data: ${delta('crlf')}\r\n\r\n`))).toEqual([
      { type: 'delta', text: 'crlf' },
    ]);
  });

  it('reads a page the supervisor captured', async () => {
    const frame = screenshotFrame({
      url: 'https://example.com',
      width: 1456,
      height: 819,
      dataUrl: 'data:image/png;base64,iVBORw==',
    });

    expect(await collect(streamOf(`data: ${frame}\n\n`))).toEqual([
      {
        type: 'screenshot',
        url: 'https://example.com',
        width: 1456,
        height: 819,
        dataUrl: 'data:image/png;base64,iVBORw==',
      },
    ]);
  });

  // Only the image is required. The rest is caption material, and a frame without it is still
  // worth showing.
  it('reads a captured page that named neither address nor size', async () => {
    const frame = screenshotFrame({ dataUrl: 'data:image/png;base64,iVBORw==' });

    expect(await collect(streamOf(`data: ${frame}\n\n`))).toEqual([
      { type: 'screenshot', url: null, width: null, height: null, dataUrl: 'data:image/png;base64,iVBORw==' },
    ]);
  });

  it('skips a screenshot frame that carries no image', async () => {
    const frame = screenshotFrame({ url: 'https://example.com' });

    expect(await collect(streamOf(`data: ${frame}\n\n`))).toEqual([]);
  });
});
