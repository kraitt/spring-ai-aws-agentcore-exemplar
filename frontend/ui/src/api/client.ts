/**
 * The five calls the application makes to its own backend.
 *
 * Every one is same-origin and carries the session cookie. No token is ever sent from here --
 * the browser does not have one, by design.
 */

export interface Session {
  username: string;
  conversationId: string;
  /** The Bedrock model the supervisor invokes; null when the deployment did not record it. */
  supervisorModelId?: string | null;
  /** The Bedrock model the specialist agents invoke; null likewise. */
  agentModelId?: string | null;
}

/** Raised when the backend says the session is gone, so the interface can return to login. */
export class UnauthenticatedError extends Error {
  constructor() {
    super('Not signed in');
    this.name = 'UnauthenticatedError';
  }
}

/** Raised when the backend answered, but not with what was asked for. */
export class RequestFailedError extends Error {
  readonly status: number;

  constructor(status: number, message: string) {
    super(message);
    this.name = 'RequestFailedError';
    this.status = status;
  }
}

const json = {
  'Content-Type': 'application/json',
};

/**
 * @returns who is signed in, or null when nobody is
 *
 * Called once on load. Distinguishing "not signed in" from "the request failed" matters here:
 * the first is the normal first visit, and should not be reported as an error.
 */
export async function fetchSession(): Promise<Session | null> {
  const response = await fetch('/api/session', { credentials: 'same-origin' });
  if (response.status === 401) {
    return null;
  }
  if (!response.ok) {
    throw new RequestFailedError(response.status, 'Could not read the session');
  }
  return (await response.json()) as Session;
}

export async function signIn(username: string, password: string): Promise<Session> {
  const response = await fetch('/api/login', {
    method: 'POST',
    credentials: 'same-origin',
    headers: json,
    body: JSON.stringify({ username, password }),
  });
  if (response.status === 401) {
    throw new UnauthenticatedError();
  }
  if (!response.ok) {
    throw new RequestFailedError(response.status, 'Sign-in could not be completed');
  }
  return (await response.json()) as Session;
}

export async function signOut(): Promise<void> {
  await fetch('/api/logout', { method: 'POST', credentials: 'same-origin' });
}

/** @returns the id of the newly started conversation */
export async function newConversation(): Promise<string> {
  const response = await fetch('/api/conversation', {
    method: 'POST',
    credentials: 'same-origin',
  });
  if (response.status === 401) {
    throw new UnauthenticatedError();
  }
  if (!response.ok) {
    throw new RequestFailedError(response.status, 'Could not start a new conversation');
  }
  const body = (await response.json()) as { conversationId: string };
  return body.conversationId;
}

/**
 * @param prompt what to ask the supervisor
 * @param signal aborts the request when the caller gives up on it
 * @returns the response body, to be read as it arrives
 *
 * `fetch` rather than `EventSource`: an EventSource issues a GET and cannot carry a body, and
 * the prompt has to be sent as one.
 */
export async function openChat(prompt: string, signal?: AbortSignal): Promise<ReadableStream<Uint8Array>> {
  const response = await fetch('/api/chat', {
    method: 'POST',
    credentials: 'same-origin',
    headers: json,
    body: JSON.stringify({ prompt }),
    signal: signal ?? null,
  });

  if (response.status === 401) {
    // The backend refreshed and retried already. Reaching here means the customer has to
    // sign in again.
    throw new UnauthenticatedError();
  }
  if (!response.ok) {
    const detail = await response.text();
    throw new RequestFailedError(response.status, detail.trim() || `The supervisor answered ${response.status}`);
  }
  if (!response.body) {
    throw new RequestFailedError(response.status, 'The supervisor sent no response body');
  }
  return response.body;
}
