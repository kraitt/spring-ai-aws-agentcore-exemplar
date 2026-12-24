import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterAll, afterEach, beforeAll, describe, expect, it, jest, mock } from 'bun:test';
import * as memoryModule from '../api/memory';
import * as authModule from '../auth/AuthContext';
import type { Memory } from '../api/memory';
import { ChatScreen } from './ChatScreen';

const memory: Memory = {
  actorId: 'CUST001',
  sessionId: 'conversation-1',
  longTerm: [
    {
      strategy: 'FactExtractor',
      type: 'SEMANTIC',
      namespace: '/facts/CUST001',
      records: [{ id: 'record-1', text: 'Ordered a 4K monitor', categories: [], createdAt: '2026-08-10T14:02:00Z' }],
    },
  ],
  shortTerm: [],
};

const fetchMemory = jest.fn();

// Swapped at test time and put back afterwards, and snapshotted before either - see the note
// in useMemory.test.ts for why bun:test needs this where Vitest did not. The real memory module
// is spread back in to keep MemoryUnavailableError, which the panel branches on.
const realMemory = { ...memoryModule };
const realAuth = { ...authModule };

beforeAll(() => {
  mock.module('../api/memory', () => ({ ...realMemory, fetchMemory }));
  mock.module('../auth/AuthContext', () => ({
    useAuth: () => ({ signOut: jest.fn(), sessionExpired: jest.fn() }),
  }));
});

afterAll(() => {
  mock.module('../api/memory', () => realMemory);
  mock.module('../auth/AuthContext', () => realAuth);
});

afterEach(() => {
  fetchMemory.mockReset();
});

const session = { username: 'ada@example.com', conversationId: 'conversation-1', supervisorModelId: 'example.model', agentModelId: 'example.model' };

describe('ChatScreen', () => {
  it('opens the memory panel by default and shows what memory holds', async () => {
    fetchMemory.mockResolvedValue(memory);
    render(<ChatScreen session={session} />);

    expect(screen.getByRole('complementary', { name: /memory/i })).toBeInTheDocument();
    expect(await screen.findByText('Ordered a 4K monitor')).toBeInTheDocument();
    expect(fetchMemory).toHaveBeenCalledTimes(1);
  });

  /**
   * The conversation stays readable behind the panel. Being able to ask something, look, and
   * ask again without losing the transcript is what makes this a demonstration rather than a
   * separate screen.
   */
  it('leaves the conversation in place while the panel is open', async () => {
    fetchMemory.mockResolvedValue(memory);
    render(<ChatScreen session={session} />);

    await screen.findByText('Ordered a 4K monitor');

    expect(screen.getByPlaceholderText(/ask/i)).toBeInTheDocument();
  });

  it('names the Bedrock model that is answering', async () => {
    fetchMemory.mockResolvedValue(memory);
    render(<ChatScreen session={session} />);

    await screen.findByText('Ordered a 4K monitor');

    expect(screen.getByText('example.model')).toBeInTheDocument();
  });

  it('shuts the panel when it is closed', async () => {
    fetchMemory.mockResolvedValue(memory);
    render(<ChatScreen session={session} />);

    await screen.findByText('Ordered a 4K monitor');
    await userEvent.click(screen.getByRole('button', { name: /close memory/i }));

    expect(screen.queryByRole('complementary', { name: /memory/i })).not.toBeInTheDocument();
  });

  it('toggles the panel shut and open again from the header', async () => {
    fetchMemory.mockResolvedValue(memory);
    render(<ChatScreen session={session} />);

    await screen.findByText('Ordered a 4K monitor');
    await userEvent.click(screen.getByRole('button', { name: /^memory$/i }));
    expect(screen.queryByRole('complementary', { name: /memory/i })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: /^memory$/i }));
    expect(await screen.findByText('Ordered a 4K monitor')).toBeInTheDocument();
  });
});
