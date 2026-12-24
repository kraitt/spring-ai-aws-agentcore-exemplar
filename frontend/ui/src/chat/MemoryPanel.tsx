import { Button } from '../ui/Button';
import type { ConversationEvent, Memory, StrategyRecords } from '../api/memory';
import './MemoryPanel.css';

interface MemoryPanelProps {
  memory: Memory | null;
  loading: boolean;
  /** Why memory could not be read, null when it could. Shown instead of the two halves. */
  unavailable: string | null;
  onRefresh: () => void;
  onClose: () => void;
}

/**
 * What AgentCore Memory holds for this customer, beside the conversation that produced it.
 *
 * The two halves are shown as what they are rather than merged into one list: the long term
 * half is grouped by the strategy that extracted it and labelled with the namespace it was read
 * from, and the short term half is this conversation's raw events. Seeing them apart is the
 * point -- starting a new conversation empties the second while the first stays, which is the
 * clearest statement of what the two are.
 */
export function MemoryPanel({ memory, loading, unavailable, onRefresh, onClose }: MemoryPanelProps) {
  return (
    <aside className="memory" aria-label="Memory">
      <header className="memory__header">
        <h2 className="memory__title">Memory</h2>
        <div className="memory__actions">
          <Button variant="quiet" size="small" onClick={onRefresh} disabled={loading}>
            {loading ? 'Refreshing…' : 'Refresh'}
          </Button>
          <button type="button" className="memory__close" onClick={onClose} aria-label="Close memory">
            <svg viewBox="0 0 16 16" aria-hidden="true" focusable="false">
              <path d="M4 4l8 8M12 4l-8 8" />
            </svg>
          </button>
        </div>
      </header>

      <div className="memory__body">
        {unavailable ? (
          <Unavailable reason={unavailable} />
        ) : memory ? (
          <>
            <LongTerm groups={memory.longTerm} actorId={memory.actorId} />
            <ShortTerm events={memory.shortTerm} sessionId={memory.sessionId} />
          </>
        ) : loading ? (
          <p className="memory__note">Reading what memory holds…</p>
        ) : null}
      </div>
    </aside>
  );
}

/**
 * Why memory could not be read. Deliberately not the empty state: an unreadable memory shown as
 * an empty one is a broken demonstration presented as a working one.
 */
function Unavailable({ reason }: { reason: string }) {
  return (
    <section className="memory__section">
      <p className="memory__unavailable">Memory could not be read.</p>
      <p className="memory__reason mono">{reason}</p>
    </section>
  );
}

function LongTerm({ groups, actorId }: { groups: StrategyRecords[]; actorId: string }) {
  return (
    <section className="memory__section">
      <div className="memory__heading">
        <h3 className="memory__section-title">Long term</h3>
        <span className="mono memory__actor">{actorId}</span>
      </div>

      {groups.length === 0 ? (
        <p className="memory__note">This memory declares no strategies, so nothing is extracted from conversations.</p>
      ) : (
        groups.map((group) => (
          <article key={group.namespace} className="memory__group">
            <div className="memory__group-head">
              <span className="memory__strategy">{group.strategy}</span>
              <span className="mono memory__namespace" title={group.namespace}>
                {group.namespace}
              </span>
            </div>

            {group.records.length === 0 ? (
              // The normal state for the first minute after a conversation, and the reason this
              // sentence exists: without it an empty group reads as a feature that does not work.
              <p className="memory__note">
                Nothing extracted yet. AgentCore writes these in the background after a conversation, so they can take
                a minute to appear.
              </p>
            ) : (
              <ul className="memory__records">
                {group.records.map((record) => (
                  <li key={record.id} className="memory__record">
                    <div className="memory__record-head">
                      <span className="memory__record-text">{record.text}</span>
                      <time className="memory__at" dateTime={record.createdAt}>
                        {timeOf(record.createdAt)}
                      </time>
                    </div>
                    {record.categories.length > 0 && (
                      <ul className="memory__categories">
                        {record.categories.map((category) => (
                          <li key={category} className="mono memory__category">
                            {category}
                          </li>
                        ))}
                      </ul>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </article>
        ))
      )}
    </section>
  );
}

function ShortTerm({ events, sessionId }: { events: ConversationEvent[]; sessionId: string }) {
  return (
    <section className="memory__section">
      <div className="memory__heading">
        <h3 className="memory__section-title">Short term</h3>
        <span className="mono memory__actor" title={sessionId}>
          {sessionId.slice(0, 8)}
        </span>
      </div>

      {events.length === 0 ? (
        <p className="memory__note">Nothing recorded in this conversation yet.</p>
      ) : (
        <ol className="memory__events">
          {events.map((event) => (
            <li key={event.id} className="memory__event">
              <div className="memory__event-head">
                <span className="memory__role">{event.role}</span>
                <time className="memory__at" dateTime={event.at}>
                  {timeOf(event.at)}
                </time>
              </div>
              {/*
                Clamped in CSS rather than cut here, with the whole turn on the title. A
                supervisor answer runs to hundreds of words and the transcript beside this panel
                is already showing it -- this section is a record of what was recorded and when,
                not a second copy of the conversation.
              */}
              <span className="memory__event-text" title={event.text}>
                {event.text}
              </span>
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}

/**
 * @returns the time of day, or the raw value when it is not a date
 *
 * Time rather than the full timestamp: everything in this panel happened today, in the session
 * being watched, and the only question anyone asks of it is how long ago.
 */
function timeOf(value: string): string {
  const at = new Date(value);
  return Number.isNaN(at.getTime())
    ? value
    : at.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit' });
}
