import { useId, useRef, useState, type FormEvent, type KeyboardEvent } from 'react';
import { Button } from '../ui/Button';
import './Composer.css';

interface ComposerProps {
  onAsk: (prompt: string) => void;
  streaming: boolean;
}

/**
 * Where a turn is typed.
 *
 * Disabled while an answer is streaming: the turns share one AgentCore session, so a second
 * invocation would interleave with the first.
 *
 * The box starts at three lines and grows with what is typed, up to a cap, so a one-line
 * question does not sit in a page-sized field.
 */
export function Composer({ onAsk, streaming }: ComposerProps) {
  const [prompt, setPrompt] = useState('');
  const input = useRef<HTMLTextAreaElement>(null);
  const hintId = useId();

  const ready = prompt.trim().length > 0 && !streaming;

  function submit(event?: FormEvent) {
    event?.preventDefault();
    if (!ready) {
      return;
    }
    onAsk(prompt.trim());
    setPrompt('');
    input.current?.focus();
  }

  function onKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    // Enter sends, Shift+Enter breaks the line -- the convention for anything conversational.
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      submit();
    }
  }

  return (
    <form className="composer" onSubmit={submit}>
      <div className="composer__box">
        <textarea
          ref={input}
          className="composer__input"
          rows={3}
          aria-label="Message"
          aria-describedby={hintId}
          placeholder={streaming ? 'Waiting for the supervisor…' : 'Ask about an order, a product, or a problem…'}
          value={prompt}
          disabled={streaming}
          onChange={(event) => setPrompt(event.target.value)}
          onKeyDown={onKeyDown}
        />
        <div className="composer__bar">
          <span className="composer__hint" id={hintId}>
            Enter to send, Shift+Enter for a new line
          </span>
          <Button type="submit" size="small" disabled={!ready}>
            Send
          </Button>
        </div>
      </div>
    </form>
  );
}
