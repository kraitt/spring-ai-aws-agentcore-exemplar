import { useEffect, useLayoutEffect, useRef } from 'react';
import { Message } from './Message';
import type { Turn } from './conversationReducer';
import './MessageList.css';

/**
 * The transcript, pinned to the newest turn as it grows.
 */
export function MessageList({ turns }: { turns: Turn[] }) {
  const scroller = useRef<HTMLDivElement>(null);

  // Any change to the turns -- the question, each word of the answer, a captured page, the error
  // that ends a failed answer -- lands the view on the last line. It runs on the turns
  // themselves rather than on the text, because a page or an error makes the transcript taller
  // without adding a character. It is a layout effect and an instant jump, so the new content is
  // never painted below the fold first and nothing is left to animate towards.
  useLayoutEffect(() => {
    pinToBottom(scroller.current);
  }, [turns]);

  // A captured page only takes its height once the image has decoded, which is after the
  // render that added it. Images do not bubble `load`, so it is caught on the way down.
  useEffect(() => {
    const element = scroller.current;
    if (!element) {
      return;
    }
    const follow = () => pinToBottom(element);
    element.addEventListener('load', follow, true);
    return () => element.removeEventListener('load', follow, true);
  }, []);

  const empty = turns.length === 0;

  // One element in both states, so the listener above stays attached when the first turn
  // replaces the welcome.
  return (
    <div ref={scroller} className={empty ? 'messages messages--empty' : 'messages'}>
      {empty ? (
        <div className="messages__welcome">
          <h2 className="messages__welcome-title">Start a conversation</h2>
          <p className="messages__welcome-text">
            The supervisor coordinates four specialist agents — orders, products,
            personalisation and troubleshooting. Ask it anything a customer would.
          </p>
        </div>
      ) : (
        <div className="messages__column">
          {turns.map((turn) => (
            <Message key={turn.id} turn={turn} />
          ))}
        </div>
      )}
    </div>
  );
}

/**
 * Scrolls the container itself rather than bringing a marker into view: a marker stops at the
 * content's edge and leaves the container's bottom padding out of sight.
 */
function pinToBottom(element: HTMLElement | null) {
  if (element) {
    element.scrollTop = element.scrollHeight;
  }
}
