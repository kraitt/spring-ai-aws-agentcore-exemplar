import { act, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, describe, expect, it, jest } from 'bun:test';
import { Waiting } from './Waiting';

/** @param ms how far to move the clock, letting React flush the state each tick produced */
async function pass(ms: number) {
  await act(async () => {
    jest.advanceTimersByTime(ms);
  });
}

describe('Waiting', () => {
  beforeEach(() => {
    jest.useFakeTimers();
  });

  afterEach(() => {
    jest.useRealTimers();
  });

  it('says what is happening', () => {
    render(<Waiting />);

    expect(screen.getByText('Thinking')).toBeInTheDocument();
  });

  it('stays quiet about the clock while the wait is still short', async () => {
    render(<Waiting />);
    await pass(1000);

    expect(screen.queryByTestId('waiting-elapsed')).not.toBeInTheDocument();
  });

  it('counts the wait up once it is long enough to notice', async () => {
    render(<Waiting />);
    await pass(3000);

    expect(screen.getByTestId('waiting-elapsed')).toHaveTextContent('3s');

    await pass(4000);
    expect(screen.getByTestId('waiting-elapsed')).toHaveTextContent('7s');
  });

  it('counts past a minute in minutes and seconds', async () => {
    render(<Waiting />);
    await pass(64_000);

    expect(screen.getByTestId('waiting-elapsed')).toHaveTextContent('1m 04s');
  });

  /* The turn is inside a polite live region, so a figure that changes every second would be
     read out every second. The screen reader hears the word and nothing else. */
  it('keeps the ticking figure out of the announcement', async () => {
    render(<Waiting />);
    await pass(3000);

    expect(screen.getByTestId('waiting-elapsed')).toHaveAttribute('aria-hidden', 'true');
  });

  it('stops counting once the wait is over', async () => {
    const { unmount } = render(<Waiting />);
    await pass(3000);
    unmount();

    expect(jest.getTimerCount()).toBe(0);
  });
});
