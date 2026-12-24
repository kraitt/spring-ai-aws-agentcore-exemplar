import { useState, type FormEvent } from 'react';
import { Button } from '../ui/Button';
import { Field } from '../ui/Field';
import { Mark } from '../ui/Mark';
import './LoginScreen.css';

interface LoginScreenProps {
  onSignIn: (username: string, password: string) => Promise<void>;
  error: string | null;
}

/** The specialists the supervisor routes to. The empty conversation names the same four. */
const SPECIALISTS = ['Orders', 'Products', 'Personalisation', 'Troubleshooting'];

/**
 * The split screen: a navy brand panel saying what the console is on the left, the sign-in form
 * on white to the right. The panel is the one large area of colour in the interface; the form
 * beside it is deliberately plain.
 */
export function LoginScreen({ onSignIn, error }: LoginScreenProps) {
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [submitting, setSubmitting] = useState(false);

  const ready = username.trim().length > 0 && password.length > 0 && !submitting;

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (!ready) {
      return;
    }
    setSubmitting(true);
    try {
      await onSignIn(username.trim(), password);
    } catch {
      // The message is held by the auth context and arrives back as the `error` prop.
      // Clearing the password on failure means a retry starts from a known state.
      setPassword('');
    } finally {
      setSubmitting(false);
    }
  }

  return (
    <div className="login">
      <aside className="login__brand">
        <div className="login__product">
          <Mark inverse className="login__mark" />
          <h1 className="login__title">Customer Support Console</h1>
        </div>

        <div className="login__about">
          <p className="login__lede">
            Answer customer questions with a supervisor agent that hands each request to one of four specialists.
          </p>
          <ul className="login__specialists">
            {SPECIALISTS.map((name) => (
              <li key={name} className="login__specialist">
                {name}
              </li>
            ))}
          </ul>
        </div>

        <p className="login__platform">Runs on Amazon Bedrock AgentCore</p>
      </aside>

      <main className="login__panel">
        <form className="login__form" onSubmit={submit} noValidate>
          <div className="login__heading">
            <h2 className="login__form-title">Sign in</h2>
            <p className="login__hint">Use your account in the Amazon Cognito support pool.</p>
          </div>

          <Field
            label="Email"
            type="email"
            name="username"
            autoComplete="username"
            placeholder="you@example.com"
            value={username}
            onChange={(event) => setUsername(event.target.value)}
          />
          <Field
            label="Password"
            type="password"
            name="password"
            autoComplete="current-password"
            value={password}
            onChange={(event) => setPassword(event.target.value)}
          />

          {error && (
            <p className="login__error" role="alert">
              {error}
            </p>
          )}

          <Button type="submit" disabled={!ready} className="login__submit">
            {submitting ? 'Signing in…' : 'Sign in'}
          </Button>
        </form>
      </main>
    </div>
  );
}
