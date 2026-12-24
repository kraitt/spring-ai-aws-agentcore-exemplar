import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, jest } from 'bun:test';
import { LoginScreen } from './LoginScreen';

describe('LoginScreen', () => {
  it('will not submit until both fields have something in them', async () => {
    const onSignIn = jest.fn().mockResolvedValue(undefined);
    render(<LoginScreen onSignIn={onSignIn} error={null} />);

    const submit = screen.getByRole('button', { name: /sign in/i });
    expect(submit).toBeDisabled();

    await userEvent.type(screen.getByLabelText(/email/i), 'ada@example.com');
    expect(submit).toBeDisabled();

    await userEvent.type(screen.getByLabelText(/password/i), 'secret');
    expect(submit).toBeEnabled();
  });

  it('will not submit a username that is only whitespace', async () => {
    render(<LoginScreen onSignIn={jest.fn()} error={null} />);

    await userEvent.type(screen.getByLabelText(/email/i), '   ');
    await userEvent.type(screen.getByLabelText(/password/i), 'secret');

    expect(screen.getByRole('button', { name: /sign in/i })).toBeDisabled();
  });

  it('signs in with the trimmed email and the password as typed', async () => {
    const onSignIn = jest.fn().mockResolvedValue(undefined);
    render(<LoginScreen onSignIn={onSignIn} error={null} />);

    await userEvent.type(screen.getByLabelText(/email/i), '  ada@example.com  ');
    await userEvent.type(screen.getByLabelText(/password/i), ' secret ');
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }));

    // The email is trimmed; the password is not -- leading and trailing spaces are part of it.
    expect(onSignIn).toHaveBeenCalledWith('ada@example.com', ' secret ');
  });

  it('shows the failure and clears the password, without ever rendering it', async () => {
    const onSignIn = jest.fn().mockRejectedValue(new Error('rejected'));
    const { rerender } = render(<LoginScreen onSignIn={onSignIn} error={null} />);

    await userEvent.type(screen.getByLabelText(/email/i), 'ada@example.com');
    await userEvent.type(screen.getByLabelText(/password/i), 'hunter2');
    await userEvent.click(screen.getByRole('button', { name: /sign in/i }));

    rerender(<LoginScreen onSignIn={onSignIn} error="Sign-in failed. Check the email address and password." />);

    expect(await screen.findByRole('alert')).toHaveTextContent(/sign-in failed/i);
    await waitFor(() => expect(screen.getByLabelText(/password/i)).toHaveValue(''));
    expect(document.body.textContent).not.toContain('hunter2');
  });

  it('keeps the password out of the accessible markup', () => {
    render(<LoginScreen onSignIn={jest.fn()} error={null} />);

    expect(screen.getByLabelText(/password/i)).toHaveAttribute('type', 'password');
  });
});
