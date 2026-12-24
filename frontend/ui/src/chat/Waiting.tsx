import { useEffect, useState } from 'react';
import './Waiting.css';

/**
 * The wait before the supervisor's first word.
 *
 * A static "Thinking…" says nothing after the first second: the one thing anyone actually wants
 * to know during a long wait is whether it is still moving, and how long it has been. So this
 * reads as an instrument rather than a chat bubble -- the word, a scanning bar on the same 1.1s
 * beat as the streaming cursor, and a clock that starts once the wait is worth noticing.
 *
 * The stream carries no tool frames, so the interface has no honest way to name a stage. It
 * counts the time it can actually see instead of inventing "consulting the order system".
 */
export function Waiting() {
  const seconds = useElapsedSeconds();

  return (
    <p className="waiting">
      <span className="waiting__label">Thinking</span>
      <span className="waiting__scan" aria-hidden="true" />
      {seconds >= QUIET_SECONDS && (
        // Hidden from the announcement: the turn sits in a polite live region, and a figure
        // that changes every second would be read out every second.
        <span className="waiting__elapsed" data-testid="waiting-elapsed" aria-hidden="true">
          {formatElapsed(seconds)}
        </span>
      )}
    </p>
  );
}

/** Short waits are normal and unremarkable, so the clock stays out of the way until this. */
const QUIET_SECONDS = 2;

/**
 * @returns whole seconds since the wait began, updated as they pass
 *
 * Measured against the wall clock rather than counted per tick: a backgrounded tab throttles
 * the interval, and a count of ticks would come back reading a wait far shorter than the one
 * the customer just sat through.
 */
function useElapsedSeconds(): number {
  const [seconds, setSeconds] = useState(0);

  useEffect(() => {
    const started = Date.now();
    const tick = setInterval(() => setSeconds(Math.floor((Date.now() - started) / 1000)), 1000);
    return () => clearInterval(tick);
  }, []);

  return seconds;
}

/** @returns the wait as `7s`, or `1m 04s` once it runs past a minute */
function formatElapsed(seconds: number): string {
  if (seconds < 60) {
    return `${seconds}s`;
  }
  return `${Math.floor(seconds / 60)}m ${String(seconds % 60).padStart(2, '0')}s`;
}
