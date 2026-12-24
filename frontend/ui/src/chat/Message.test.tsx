import { render, screen } from '@testing-library/react';
import { describe, expect, it } from 'bun:test';
import { Message } from './Message';
import type { Turn } from './conversationReducer';

const turn = (overrides: Partial<Turn>): Turn => ({
  id: 'a1',
  role: 'assistant',
  text: '',
  status: 'complete',
  ...overrides,
});

describe('Message', () => {
  it('names who is speaking', () => {
    render(<Message turn={turn({ role: 'user', text: 'hello' })} />);
    expect(screen.getByText(/^you$/i)).toBeInTheDocument();
  });

  it('waits visibly until the first word arrives', () => {
    render(<Message turn={turn({ text: '', status: 'streaming' })} />);

    expect(screen.getByText('Thinking')).toBeInTheDocument();
    expect(screen.queryByTestId('streaming-cursor')).not.toBeInTheDocument();
  });

  it('drops the wait as soon as there is something to read', () => {
    render(<Message turn={turn({ text: 'Your order ', status: 'streaming' })} />);

    expect(screen.queryByText('Thinking')).not.toBeInTheDocument();
  });

  it('shows the cursor while the supervisor is writing', () => {
    render(<Message turn={turn({ text: 'Your order ', status: 'streaming' })} />);

    expect(screen.getByTestId('streaming-cursor')).toBeInTheDocument();
  });

  it('shows no cursor once the turn is finished', () => {
    render(<Message turn={turn({ text: 'Your order is on its way.', status: 'complete' })} />);

    expect(screen.queryByTestId('streaming-cursor')).not.toBeInTheDocument();
  });

  it('keeps the partial answer and marks it incomplete when the turn failed', () => {
    // The supervisor flushes its content block before failing so this text survives. Showing
    // it, and saying it is incomplete, is the whole point of that.
    render(
      <Message
        turn={turn({
          text: 'I checked your order and ',
          status: 'failed',
          error: { message: 'connection reset', errorType: 'IllegalStateException' },
        })}
      />,
    );

    expect(screen.getByText(/I checked your order and/)).toBeInTheDocument();
    expect(screen.getByRole('alert')).toHaveTextContent('connection reset');
    expect(screen.getByText('IllegalStateException')).toBeInTheDocument();
    expect(screen.getByText(/incomplete/i)).toBeInTheDocument();
  });

  it('shows the error alone when the turn failed before any text', () => {
    render(
      <Message
        turn={turn({
          text: '',
          status: 'failed',
          error: { message: 'runtime unavailable', errorType: 'HttpServerErrorException' },
        })}
      />,
    );

    expect(screen.getByRole('alert')).toHaveTextContent('runtime unavailable');
    expect(screen.queryByText(/incomplete/i)).not.toBeInTheDocument();
  });

  it('shows a page the supervisor captured, captioned with its address', () => {
    render(
      <Message
        turn={turn({
          text: 'That page shows the pricing table.',
          screenshots: [
            {
              url: 'https://example.com/pricing',
              width: 1456,
              height: 819,
              dataUrl: 'data:image/png;base64,iVBORw==',
            },
          ],
        })}
      />,
    );

    const image = screen.getByAltText('Screenshot of https://example.com/pricing');
    expect(image).toHaveAttribute('src', 'data:image/png;base64,iVBORw==');
    expect(screen.getByText('https://example.com/pricing')).toBeInTheDocument();
    expect(screen.getByText('1456×819')).toBeInTheDocument();
  });

  it('shows every page captured in one turn', () => {
    render(
      <Message
        turn={turn({
          text: 'Both pages.',
          screenshots: [
            { url: 'https://a.example', width: 1, height: 2, dataUrl: 'data:image/png;base64,a' },
            { url: 'https://b.example', width: 1, height: 2, dataUrl: 'data:image/png;base64,b' },
          ],
        })}
      />,
    );

    expect(screen.getAllByRole('img')).toHaveLength(2);
  });

  /** A frame may arrive with the image alone; it is still worth showing. */
  it('describes a captured page that named no address', () => {
    render(
      <Message
        turn={turn({
          text: 'Here it is.',
          screenshots: [{ url: null, width: null, height: null, dataUrl: 'data:image/png;base64,a' }],
        })}
      />,
    );

    expect(screen.getByAltText('Screenshot of the page the supervisor opened')).toBeInTheDocument();
    expect(screen.getByText('captured page')).toBeInTheDocument();
  });

  it('shows nothing extra for a turn that captured no page', () => {
    render(<Message turn={turn({ text: 'No browsing needed.' })} />);

    expect(screen.queryByRole('img')).not.toBeInTheDocument();
  });
});
