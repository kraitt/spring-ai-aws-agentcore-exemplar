import { useCallback, useEffect, useRef, useState } from 'react';
import { UnauthenticatedError } from '../api/client';
import { fetchMemory, MemoryUnavailableError, type Memory } from '../api/memory';

interface UseMemory {
  memory: Memory | null;
  loading: boolean;
  /** Why memory could not be read, null when it could. Rendered instead of an empty panel. */
  unavailable: string | null;
  refresh: () => Promise<void>;
}

interface UseMemoryOptions {
  /** Whether the panel is showing. Nothing is read while it is shut. */
  open: boolean;
  onSessionExpired: () => void;
}

/** How often an open panel reads memory again. */
const REFRESH_EVERY_MS = 10_000;

/**
 * Reads what AgentCore Memory holds: on open, on refresh, and every ten seconds while open.
 *
 * The records appear in the background some time after the turn that caused them, so an open
 * panel keeps asking rather than waiting for a click. The timer runs only while the panel is
 * open, so a shut panel costs no AWS calls.
 */
export function useMemory({ open, onSessionExpired }: UseMemoryOptions): UseMemory {
  const [memory, setMemory] = useState<Memory | null>(null);
  const [loading, setLoading] = useState(false);
  const [unavailable, setUnavailable] = useState<string | null>(null);
  // Only one read at a time. Two in flight would race to set the result, and the slower one
  // would win -- showing the older memory as though it were the newer.
  const inFlight = useRef(false);
  // Held in a ref rather than closed over, so that `read` never changes identity. The effect
  // below fires on that identity, and a caller passing an unmemoised callback would otherwise
  // re-run it on every render -- a request loop behind an open panel, caused by nothing the
  // panel did.
  const onExpired = useRef(onSessionExpired);
  onExpired.current = onSessionExpired;

  const read = useCallback(async () => {
    if (inFlight.current) {
      return;
    }
    inFlight.current = true;
    setLoading(true);
    try {
      setMemory(await fetchMemory());
      setUnavailable(null);
    } catch (failure) {
      if (failure instanceof UnauthenticatedError) {
        // Handed back to the application rather than shown here: the answer is the login
        // screen, not a message inside a panel over a conversation that has ended.
        onExpired.current();
        return;
      }
      // The memory is cleared as well as the reason being set, so a failed refresh cannot
      // leave the previous answer on screen looking current.
      setMemory(null);
      setUnavailable(
        failure instanceof MemoryUnavailableError
          ? failure.message
          : 'What memory holds could not be read just now.',
      );
    } finally {
      inFlight.current = false;
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    if (!open) {
      return;
    }
    void read();
    // A tick that lands while a read is still in flight is dropped by the guard in `read`,
    // so a slow answer never has a second request stacked behind it.
    const timer = setInterval(() => void read(), REFRESH_EVERY_MS);
    return () => clearInterval(timer);
  }, [open, read]);

  return { memory, loading, unavailable, refresh: read };
}
