/**
 * The turns of a conversation, and the transitions between them.
 *
 * Pure: no fetch, no timers, no React. The streaming orchestration in `useConversation`
 * dispatches into this and nothing else holds conversation state.
 */

/** One turn, spoken by the customer or the supervisor. */
export interface Turn {
  id: string;
  role: 'user' | 'assistant';
  text: string;
  status: TurnStatus;
  error?: TurnError;
  /** Pages the supervisor's browser tool captured while answering, in the order they arrived. */
  screenshots?: Screenshot[];
}

/**
 * A page the supervisor captured, carried inline as a data URL.
 *
 * The image never passed through the model: the supervisor sends it on its own frame so it can
 * be shown beside the answer rather than described in it.
 */
export interface Screenshot {
  url: string | null;
  width: number | null;
  height: number | null;
  dataUrl: string;
}

/**
 * `failed` keeps whatever text arrived before the failure. A turn that failed before any text
 * is simply `failed` with an empty string -- the interface distinguishes the two by looking,
 * which is one fewer state than naming it separately would cost.
 */
export type TurnStatus = 'streaming' | 'complete' | 'failed';

export interface TurnError {
  message: string;
  errorType: string;
}

export type ConversationAction =
  | { type: 'ask'; id: string; text: string }
  | { type: 'answering'; id: string }
  | { type: 'delta'; id: string; text: string }
  | { type: 'screenshot'; id: string; screenshot: Screenshot }
  | { type: 'complete'; id: string }
  | { type: 'failed'; id: string; message: string; errorType: string }
  | { type: 'reset' };

/**
 * @param state the turns so far
 * @param action what happened
 * @returns the turns after it
 *
 * An action naming a turn that is not there returns the state unchanged rather than throwing.
 * A late frame from an abandoned stream is a real possibility, and it should be ignored, not
 * allowed to take down the interface.
 */
export function conversationReducer(state: Turn[], action: ConversationAction): Turn[] {
  switch (action.type) {
    case 'ask':
      return [...state, { id: action.id, role: 'user', text: action.text, status: 'complete' }];

    case 'answering':
      return [...state, { id: action.id, role: 'assistant', text: '', status: 'streaming' }];

    case 'delta':
      return update(state, action.id, (turn) => ({ ...turn, text: turn.text + action.text }));

    case 'screenshot':
      // Appended rather than replaced: one turn can capture more than one page, and they are
      // shown in the order the supervisor sent them.
      return update(state, action.id, (turn) => ({
        ...turn,
        screenshots: [...(turn.screenshots ?? []), action.screenshot],
      }));

    case 'complete':
      return update(state, action.id, (turn) => ({ ...turn, status: 'complete' }));

    case 'failed':
      // The text is carried through deliberately. The supervisor goes out of its way to flush
      // what it had already sent before failing; discarding it here would waste that.
      return update(state, action.id, (turn) => ({
        ...turn,
        status: 'failed',
        error: { message: action.message, errorType: action.errorType },
      }));

    case 'reset':
      return [];
  }
}

function update(state: Turn[], id: string, change: (turn: Turn) => Turn): Turn[] {
  let found = false;
  const next = state.map((turn) => {
    if (turn.id !== id) {
      return turn;
    }
    found = true;
    return change(turn);
  });
  // Returning the original array keeps React from re-rendering over a frame that matched
  // nothing.
  return found ? next : state;
}
