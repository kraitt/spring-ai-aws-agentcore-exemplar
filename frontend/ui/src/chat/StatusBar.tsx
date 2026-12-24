import './StatusBar.css';

interface StatusBarProps {
  conversationId: string;
  streaming: boolean;
}

/**
 * Whether the supervisor is currently answering, and which runtime session the conversation is
 * running under.
 *
 * The conversation id is shown because it is the handle that correlates this conversation with
 * the runtime's CloudWatch logs -- the first thing anyone debugging will ask for. The full id is
 * on the title; eight characters are enough to find it.
 */
export function StatusBar({ conversationId, streaming }: StatusBarProps) {
  return (
    <div className="status">
      <span className={`status__state ${streaming ? 'status__state--live' : ''}`.trim()}>
        <span className="status__dot" aria-hidden="true" />
        {streaming ? 'Responding' : 'Ready'}
      </span>
      <span className="status__session" title={conversationId}>
        Session <span className="mono status__id">{conversationId.slice(0, 8)}</span>
      </span>
    </div>
  );
}
