import { useState } from 'react';
import { useAuth } from '../auth/AuthContext';
import { Button } from '../ui/Button';
import { Mark } from '../ui/Mark';
import { Composer } from './Composer';
import { MemoryPanel } from './MemoryPanel';
import { MessageList } from './MessageList';
import { ModelInfo } from './ModelInfo';
import { StatusBar } from './StatusBar';
import { useConversation } from './useConversation';
import { useMemory } from './useMemory';
import type { Session } from '../api/client';
import './ChatScreen.css';

/**
 * The console: a header carrying the product, the live status and the actions, and beneath it
 * the conversation -- transcript with the composer under it -- beside the memory pane.
 *
 * The memory pane sits beside the conversation rather than replacing it, so that asking
 * something, looking at what memory holds, and asking again is one continuous thing. On a wide
 * screen it takes its own column so it never covers the answer being read; on a narrow one it
 * lies over the right of the transcript. It starts open: what memory holds is the point of the
 * demonstration, so it is on screen from the first turn rather than behind a button.
 */
export function ChatScreen({ session }: { session: Session }) {
  const { signOut, sessionExpired } = useAuth();
  const { turns, streaming, ask, reset } = useConversation(sessionExpired);
  const [showMemory, setShowMemory] = useState(true);
  const memory = useMemory({ open: showMemory, onSessionExpired: sessionExpired });

  return (
    <div className="chat">
      <header className="chat__header">
        <div className="chat__product">
          <Mark />
          <span className="chat__product-name">Customer Support Console</span>
        </div>

        <div className="chat__toolbar">
          <StatusBar conversationId={session.conversationId} streaming={streaming} />

          <span className="chat__divider" aria-hidden="true" />

          <Button
            variant="quiet"
            size="small"
            aria-pressed={showMemory}
            onClick={() => setShowMemory((open) => !open)}
          >
            Memory
          </Button>
          <Button variant="quiet" size="small" onClick={() => void reset()} disabled={streaming}>
            New conversation
          </Button>

          <span className="chat__divider" aria-hidden="true" />

          <span className="chat__user" title={session.username}>
            {session.username}
          </span>
          <Button variant="quiet" size="small" onClick={() => void signOut()}>
            Sign out
          </Button>
        </div>
      </header>

      <div className="chat__body">
        <section className="chat__conversation" aria-label="Conversation">
          <MessageList turns={turns} />
          <div className="chat__composer">
            <Composer onAsk={(prompt) => void ask(prompt)} streaming={streaming} />
            <ModelInfo
              supervisorModelId={session.supervisorModelId}
              agentModelId={session.agentModelId}
            />
          </div>
        </section>

        {showMemory && (
          <MemoryPanel
            memory={memory.memory}
            loading={memory.loading}
            unavailable={memory.unavailable}
            onRefresh={() => void memory.refresh()}
            onClose={() => setShowMemory(false)}
          />
        )}
      </div>
    </div>
  );
}
