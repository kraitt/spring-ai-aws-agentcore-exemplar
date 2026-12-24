import type { Turn } from './conversationReducer';
import { Waiting } from './Waiting';
import './Message.css';

/**
 * One turn.
 *
 * No bubbles. The supervisor's turn is marked by a rule down its left edge, which becomes the
 * accent while it is being written; the customer's sits in a tinted panel. That is the whole
 * distinction, and it keeps the column reading as a transcript rather than a messaging app.
 *
 * A turn may also carry pages the supervisor's browser tool captured. They are shown as plain
 * bordered figures under the answer, captioned with the address in monospace -- evidence
 * attached to the transcript, not illustration.
 */
export function Message({ turn }: { turn: Turn }) {
  const assistant = turn.role === 'assistant';
  const streaming = turn.status === 'streaming';

  return (
    <article
      className={`message message--${turn.role} ${streaming ? 'message--streaming' : ''}`.trim()}
      aria-live={streaming ? 'polite' : undefined}
    >
      <span className="label message__role">{assistant ? 'Supervisor' : 'You'}</span>

      {turn.text && <p className="message__text">{turn.text}</p>}

      {streaming && !turn.text && <Waiting />}

      {streaming && turn.text && <span className="cursor" data-testid="streaming-cursor" />}

      {turn.screenshots?.map((shot, index) => (
        <figure className="message__capture" key={`${turn.id}-capture-${index}`}>
          <img
            className="message__capture-image"
            src={shot.dataUrl}
            width={shot.width ?? undefined}
            height={shot.height ?? undefined}
            alt={shot.url ? `Screenshot of ${shot.url}` : 'Screenshot of the page the supervisor opened'}
          />
          <figcaption className="mono message__capture-caption">
            {shot.url ?? 'captured page'}
            {shot.width && shot.height && (
              <span className="message__capture-size">
                {shot.width}×{shot.height}
              </span>
            )}
          </figcaption>
        </figure>
      ))}

      {turn.status === 'failed' && turn.error && (
        <p className="message__error" role="alert">
          <span className="mono message__error-type">{turn.error.errorType}</span>
          {turn.error.message}
          {turn.text && <span className="message__error-note">The answer above is incomplete.</span>}
        </p>
      )}
    </article>
  );
}
