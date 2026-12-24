import { createContext, useCallback, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import {
  fetchSession,
  signIn as requestSignIn,
  signOut as requestSignOut,
  UnauthenticatedError,
  type Session,
} from '../api/client';

type AuthStatus = 'loading' | 'signed-in' | 'signed-out';

interface Auth {
  session: Session | null;
  status: AuthStatus;
  error: string | null;
  signIn: (username: string, password: string) => Promise<void>;
  signOut: () => Promise<void>;
  /** Called when a request discovers the session has gone, to drop back to the login screen. */
  sessionExpired: () => void;
}

const AuthContext = createContext<Auth | null>(null);

/**
 * Holds who is signed in.
 *
 * There is no token here and nothing is persisted to storage: the session lives in an
 * HttpOnly cookie the browser sends automatically, so a page reload is answered by asking the
 * backend rather than by reading anything back out of JavaScript.
 */
export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSession] = useState<Session | null>(null);
  const [status, setStatus] = useState<AuthStatus>('loading');
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let current = true;
    // The `loading` state exists so a reload by someone already signed in does not flash the
    // login screen on the way to their conversation.
    fetchSession()
      .then((found) => {
        if (!current) {
          return;
        }
        setSession(found);
        setStatus(found ? 'signed-in' : 'signed-out');
      })
      .catch(() => {
        if (current) {
          setStatus('signed-out');
        }
      });
    return () => {
      current = false;
    };
  }, []);

  const signIn = useCallback(async (username: string, password: string) => {
    setError(null);
    try {
      const found = await requestSignIn(username, password);
      setSession(found);
      setStatus('signed-in');
    } catch (failure) {
      // Deliberately the same message for a rejected password and an unknown username:
      // distinguishing them tells an attacker which usernames exist.
      setError(
        failure instanceof UnauthenticatedError
          ? 'Sign-in failed. Check the email address and password.'
          : 'Sign-in could not be completed. Try again.',
      );
      throw failure;
    }
  }, []);

  const signOut = useCallback(async () => {
    await requestSignOut();
    setSession(null);
    setStatus('signed-out');
  }, []);

  const sessionExpired = useCallback(() => {
    setSession(null);
    setStatus('signed-out');
    setError('Your session expired. Sign in again to continue.');
  }, []);

  const value = useMemo(
    () => ({ session, status, error, signIn, signOut, sessionExpired }),
    [session, status, error, signIn, signOut, sessionExpired],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): Auth {
  const auth = useContext(AuthContext);
  if (!auth) {
    throw new Error('useAuth must be used inside an AuthProvider');
  }
  return auth;
}
