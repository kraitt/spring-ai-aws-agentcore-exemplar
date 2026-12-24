/**
 * Reads what AgentCore Memory holds for the signed-in customer.
 *
 * Same-origin and cookie-borne like the rest of `client.ts`. The actor is never sent from here
 * -- the backend derives it from the session, so the browser cannot ask for another customer's
 * memory.
 */

import { RequestFailedError, UnauthenticatedError } from './client';

/** One thing AgentCore extracted about the customer and wrote into a namespace. */
export interface ExtractedRecord {
  id: string;
  /**
   * What it says, as a sentence. The strategies do not agree on a shape -- `PreferenceLearner`
   * writes a JSON object around its sentence -- so the backend normalises before sending.
   */
  text: string;
  /** The topics it was tagged with, empty for the strategies that tag nothing. */
  categories: string[];
  /** When it was extracted, which is some time after the turn that caused it. */
  createdAt: string;
}

/** What one strategy has extracted. An empty `records` means it has extracted nothing yet. */
export interface StrategyRecords {
  strategy: string;
  type: string;
  /** The namespace actually queried, with `{actorId}` and `{sessionId}` filled in. */
  namespace: string;
  records: ExtractedRecord[];
}

/** One turn as AgentCore recorded it in the current conversation. */
export interface ConversationEvent {
  id: string;
  at: string;
  role: string;
  text: string;
}

export interface Memory {
  actorId: string;
  sessionId: string;
  longTerm: StrategyRecords[];
  shortTerm: ConversationEvent[];
}

/**
 * Raised when memory could not be read at all, as opposed to being read and found to hold
 * nothing.
 *
 * Its own error type because the panel has to render the two differently. Collapsing them would
 * show a missing permission as a customer the assistant has learned nothing about -- a broken
 * demonstration presented as a working one, which is the one failure this panel must not have.
 */
export class MemoryUnavailableError extends Error {
  constructor(reason: string) {
    super(reason);
    this.name = 'MemoryUnavailableError';
  }
}

/**
 * @returns both halves of what memory holds for the signed-in customer
 * @throws MemoryUnavailableError when memory cannot be read, carrying the backend's reason
 * @throws UnauthenticatedError when the session has gone
 */
export async function fetchMemory(): Promise<Memory> {
  const response = await fetch('/api/memory', { credentials: 'same-origin' });

  if (response.status === 401) {
    throw new UnauthenticatedError();
  }
  if (response.status === 503) {
    const body = (await response.json().catch(() => ({}))) as { reason?: string };
    throw new MemoryUnavailableError(body.reason ?? 'AgentCore Memory could not be read.');
  }
  if (!response.ok) {
    throw new RequestFailedError(response.status, 'Could not read what memory holds');
  }
  return (await response.json()) as Memory;
}
