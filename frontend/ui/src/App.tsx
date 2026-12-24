import { AuthProvider, useAuth } from './auth/AuthContext';
import { LoginScreen } from './auth/LoginScreen';
import { ChatScreen } from './chat/ChatScreen';

/**
 * Login or conversation, chosen by whether the backend recognises the session cookie.
 *
 * There is no router: the two screens are states rather than addresses, and giving the login
 * screen a URL would only invite someone to bookmark it.
 */
function Screen() {
  const { session, status, error, signIn } = useAuth();

  if (status === 'loading') {
    // Deliberately blank. The session check is one same-origin request, and a spinner that
    // flashes for 20ms is worse than nothing.
    return null;
  }

  if (status === 'signed-in' && session) {
    return <ChatScreen session={session} />;
  }

  return <LoginScreen onSignIn={signIn} error={error} />;
}

export function App() {
  return (
    <AuthProvider>
      <Screen />
    </AuthProvider>
  );
}
