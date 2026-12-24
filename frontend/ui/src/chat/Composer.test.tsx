import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, jest } from 'bun:test';
import { Composer } from './Composer';

describe('Composer', () => {
  it('will not send an empty or whitespace-only prompt', async () => {
    const onAsk = jest.fn();
    render(<Composer onAsk={onAsk} streaming={false} />);

    const send = screen.getByRole('button', { name: /send/i });
    expect(send).toBeDisabled();

    await userEvent.type(screen.getByLabelText(/message/i), '   ');
    expect(send).toBeDisabled();

    await userEvent.keyboard('{Enter}');
    expect(onAsk).not.toHaveBeenCalled();
  });

  it('sends the trimmed prompt and clears the input', async () => {
    const onAsk = jest.fn();
    render(<Composer onAsk={onAsk} streaming={false} />);

    const input = screen.getByLabelText(/message/i);
    await userEvent.type(input, '  where is my order  ');
    await userEvent.click(screen.getByRole('button', { name: /send/i }));

    expect(onAsk).toHaveBeenCalledWith('where is my order');
    expect(input).toHaveValue('');
  });

  it('sends on Enter and breaks the line on Shift+Enter', async () => {
    const onAsk = jest.fn();
    render(<Composer onAsk={onAsk} streaming={false} />);

    const input = screen.getByLabelText(/message/i);
    await userEvent.type(input, 'first{Shift>}{Enter}{/Shift}second');
    expect(onAsk).not.toHaveBeenCalled();
    expect(input).toHaveValue('first\nsecond');

    await userEvent.type(input, '{Enter}');
    expect(onAsk).toHaveBeenCalledWith('first\nsecond');
  });

  it('is disabled while an answer is streaming', () => {
    // The turns share one AgentCore session, so a second invocation would interleave.
    render(<Composer onAsk={jest.fn()} streaming />);

    expect(screen.getByLabelText(/message/i)).toBeDisabled();
    expect(screen.getByRole('button', { name: /send/i })).toBeDisabled();
  });
});
