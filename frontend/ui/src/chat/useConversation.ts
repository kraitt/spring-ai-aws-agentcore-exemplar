import { useCallback, useReducer, useRef, useState } from 'react';
import { newConversation, openChat, UnauthenticatedError } from '../api/client';
import { readConverseStream } from '../api/converseStream';
import { conversationReducer, type Turn } from './conversationReducer';

interface UseConversation {
  turns: Turn[];
  streaming: boolean;
  ask: (prompt: string) => Promise<void>;
  reset: () => Promise<void>;
}

/**
 * Drives one conversation: sends a turn, reads the answer as it streams, and records it.
 *
 * @param onSessionExpired called when the backend reports the session has gone, so the
 * application can return to the login screen. The backend has already refreshed and retried by
 * the time this fires
 */
export function useConversation(onSessionExpired: () => void): UseConversation {
  const [turns, dispatch] = useReducer(conversationReducer, []);
  const [streaming, setStreaming] = useState(false);
  // Only one invocation at a time: the turns share a runtime session, and overlapping them
  // would interleave two answers into the same conversation.
  const inFlight = useRef(false);

  const ask = useCallback(
    async (prompt: string) => {
      const text = prompt.trim();
      if (!text || inFlight.current) {
        return;
      }

      inFlight.current = true;
      setStreaming(true);
      const answerId = crypto.randomUUID();
      dispatch({ type: 'ask', id: crypto.randomUUID(), text });
      dispatch({ type: 'answering', id: answerId });

      // Held outside the try so the failure path can tell "failed with nothing" from "failed
      // part way through", which are shown differently.
      let sawText = false;
      try {
        const body = await openChat(text);
        let failed = false;
        let completed = false;

        for await (const event of readConverseStream(body)) {
          if (event.type === 'delta') {
            sawText = true;
            dispatch({ type: 'delta', id: answerId, text: event.text });
          } else if (event.type === 'screenshot') {
            dispatch({
              type: 'screenshot',
              id: answerId,
              screenshot: {
                url: event.url,
                width: event.width,
                height: event.height,
                dataUrl: event.dataUrl,
              },
            });
          } else if (event.type === 'error') {
            failed = true;
            dispatch({
              type: 'failed',
              id: answerId,
              message: event.message,
              errorType: event.errorType,
            });
          } else if (event.type === 'messageStop') {
            completed = true;
            dispatch({ type: 'complete', id: answerId });
          }
        }

        if (!completed && !failed) {
          // The supervisor marks an incomplete answer by omitting messageStop. Reaching the
          // end of the stream without one means the answer was cut short, whether or not an
          // error frame explained why.
          dispatch({
            type: 'failed',
            id: answerId,
            message: sawText
              ? 'The answer was cut short before it finished.'
              : 'The supervisor closed the connection without answering.',
            errorType: 'IncompleteStream',
          });
        }
      } catch (failure) {
        if (failure instanceof UnauthenticatedError) {
          onSessionExpired();
          return;
        }
        dispatch({
          type: 'failed',
          id: answerId,
          message: failure instanceof Error ? failure.message : 'The request failed.',
          errorType: failure instanceof Error ? failure.name : 'Error',
        });
      } finally {
        inFlight.current = false;
        setStreaming(false);
      }
    },
    [onSessionExpired],
  );

  const reset = useCallback(async () => {
    if (inFlight.current) {
      return;
    }
    try {
      await newConversation();
      dispatch({ type: 'reset' });
    } catch (failure) {
      if (failure instanceof UnauthenticatedError) {
        onSessionExpired();
      }
      // Any other failure leaves the conversation as it was, which is the safe outcome:
      // clearing the turns while the backend still holds the old id would mislead.
    }
  }, [onSessionExpired]);

  return { turns, streaming, ask, reset };
}
