import { describe, expect, it } from 'bun:test';
import { conversationReducer, type Turn } from './conversationReducer';

const streaming = (text: string): Turn[] => [
  { id: 'u1', role: 'user', text: 'where is my order', status: 'complete' },
  { id: 'a1', role: 'assistant', text, status: 'streaming' },
];

describe('conversationReducer', () => {
  it('appends turns in the order they were spoken', () => {
    const afterAsk = conversationReducer([], { type: 'ask', id: 'u1', text: 'hello' });
    const afterAnswering = conversationReducer(afterAsk, { type: 'answering', id: 'a1' });

    expect(afterAnswering).toEqual([
      { id: 'u1', role: 'user', text: 'hello', status: 'complete' },
      { id: 'a1', role: 'assistant', text: '', status: 'streaming' },
    ]);
  });

  it('accumulates deltas onto the named turn only', () => {
    const state = streaming('Your order ');

    const next = conversationReducer(state, { type: 'delta', id: 'a1', text: 'is on its way.' });

    expect(next[1]?.text).toBe('Your order is on its way.');
    expect(next[0]).toBe(state[0]);
  });

  it('marks a turn complete', () => {
    const next = conversationReducer(streaming('done'), { type: 'complete', id: 'a1' });

    expect(next[1]?.status).toBe('complete');
  });

  it('keeps the text already streamed when the turn fails', () => {
    // The supervisor flushes its content block before failing precisely so this text
    // survives. Discarding it here would negate that.
    const next = conversationReducer(streaming('I checked your '), {
      type: 'failed',
      id: 'a1',
      message: 'connection reset',
      errorType: 'IllegalStateException',
    });

    expect(next[1]).toEqual({
      id: 'a1',
      role: 'assistant',
      text: 'I checked your ',
      status: 'failed',
      error: { message: 'connection reset', errorType: 'IllegalStateException' },
    });
  });

  it('records a failure that arrived before any text', () => {
    const next = conversationReducer(streaming(''), {
      type: 'failed',
      id: 'a1',
      message: 'runtime unavailable',
      errorType: 'HttpServerErrorException',
    });

    expect(next[1]?.text).toBe('');
    expect(next[1]?.status).toBe('failed');
  });

  it('ignores a frame for a turn that is not there', () => {
    // A late frame from an abandoned stream should be dropped, not crash the interface.
    const state = streaming('partial');

    expect(conversationReducer(state, { type: 'delta', id: 'gone', text: 'x' })).toBe(state);
    expect(conversationReducer(state, { type: 'complete', id: 'gone' })).toBe(state);
  });

  it('clears every turn on reset', () => {
    expect(conversationReducer(streaming('anything'), { type: 'reset' })).toEqual([]);
  });

  it('never mutates the state it was given', () => {
    const state = streaming('before');

    conversationReducer(state, { type: 'delta', id: 'a1', text: ' after' });

    expect(state[1]?.text).toBe('before');
  });

  it('attaches a captured page to the turn that captured it', () => {
    const shot = { url: 'https://example.com', width: 1456, height: 819, dataUrl: 'data:image/png;base64,a' };

    const state = conversationReducer(streaming('here it is'), {
      type: 'screenshot',
      id: 'a1',
      screenshot: shot,
    });

    expect(state[1]?.screenshots).toEqual([shot]);
    expect(state[0]?.screenshots).toBeUndefined();
  });

  it('keeps every page captured in one turn, in the order they arrived', () => {
    const first = { url: 'https://a.example', width: 1, height: 2, dataUrl: 'data:image/png;base64,a' };
    const second = { url: 'https://b.example', width: 1, height: 2, dataUrl: 'data:image/png;base64,b' };

    const afterFirst = conversationReducer(streaming(''), {
      type: 'screenshot',
      id: 'a1',
      screenshot: first,
    });
    const afterSecond = conversationReducer(afterFirst, {
      type: 'screenshot',
      id: 'a1',
      screenshot: second,
    });

    expect(afterSecond[1]?.screenshots).toEqual([first, second]);
  });

  it('ignores a captured page for a turn that is no longer there', () => {
    const state = streaming('here');

    expect(
      conversationReducer(state, {
        type: 'screenshot',
        id: 'gone',
        screenshot: { url: null, width: null, height: null, dataUrl: 'data:image/png;base64,a' },
      }),
    ).toBe(state);
  });
});
