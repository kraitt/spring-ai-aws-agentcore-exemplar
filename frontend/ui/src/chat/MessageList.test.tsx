import { render } from '@testing-library/react';
import { describe, expect, it } from 'bun:test';
import { MessageList } from './MessageList';
import type { Turn } from './conversationReducer';

const question: Turn = { id: 'q1', role: 'user', text: 'Where is my order?', status: 'complete' };

const answer = (overrides: Partial<Turn>): Turn => ({
  id: 'a1',
  role: 'assistant',
  text: '',
  status: 'streaming',
  ...overrides,
});

/**
 * Renders the transcript with a scroll height the test controls. The DOM under test does no
 * layout, so the height content would have is stood in for by a number that only grows.
 */
function renderTranscript(turns: Turn[]) {
  const view = render(<MessageList turns={turns} />);
  const scroller = view.container.querySelector('.messages') as HTMLElement;
  const box = { height: 0 };
  Object.defineProperty(scroller, 'scrollHeight', { configurable: true, get: () => box.height });

  return {
    scroller,
    /** Grows the content to `height`, then shows `next`. */
    grow(height: number, next: Turn[]) {
      box.height = height;
      view.rerender(<MessageList turns={next} />);
    },
    box,
  };
}

describe('MessageList', () => {
  it('jumps to the very bottom the moment the answer arrives', () => {
    const transcript = renderTranscript([question, answer({})]);

    transcript.grow(2400, [question, answer({ text: 'Your order shipped on Tuesday.' })]);

    expect(transcript.scroller.scrollTop).toBe(2400);
  });

  it('follows a captured page added beneath the answer', () => {
    const transcript = renderTranscript([question, answer({ text: 'Here is the page.' })]);

    transcript.grow(3600, [
      question,
      answer({
        text: 'Here is the page.',
        screenshots: [{ url: 'https://example.com', width: null, height: null, dataUrl: 'data:image/png;base64,AA==' }],
      }),
    ]);

    expect(transcript.scroller.scrollTop).toBe(3600);
  });

  it('follows the error shown when the answer fails', () => {
    const transcript = renderTranscript([question, answer({ text: 'Looking that up' })]);

    transcript.grow(1800, [
      question,
      answer({ text: 'Looking that up', status: 'failed', error: { message: 'Timed out', errorType: 'AgentTimeout' } }),
    ]);

    expect(transcript.scroller.scrollTop).toBe(1800);
  });

  it('follows a captured page again once its image has loaded and taken its height', () => {
    const transcript = renderTranscript([
      question,
      answer({
        text: 'Here is the page.',
        screenshots: [{ url: 'https://example.com', width: null, height: null, dataUrl: 'data:image/png;base64,AA==' }],
      }),
    ]);

    transcript.box.height = 5200;
    transcript.scroller.querySelector('img')!.dispatchEvent(new Event('load'));

    expect(transcript.scroller.scrollTop).toBe(5200);
  });
});
