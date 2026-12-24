import { afterEach, describe, expect, it, jest } from 'bun:test';
import { fetchMemory, MemoryUnavailableError } from './memory';
import { UnauthenticatedError } from './client';

// bun:test has no stubGlobal, so fetch is swapped by hand and put back afterwards. Restoring
// matters more here than it looks: the runner shares one global between test files.
const realFetch = globalThis.fetch;

const respondWith = (status: number, body: unknown) => {
  globalThis.fetch = jest.fn(
    async () => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } }),
  ) as unknown as typeof fetch;
};

afterEach(() => {
  globalThis.fetch = realFetch;
});

describe('fetchMemory', () => {
  it('reads both halves of what memory holds', async () => {
    respondWith(200, {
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
      shortTerm: [{ id: 'event-1', at: '2026-08-10T14:02:00Z', role: 'USER', text: 'where is my order' }],
    });

    const memory = await fetchMemory();

    expect(memory.actorId).toBe('CUST001');
    expect(memory.longTerm[0]?.records[0]?.text).toBe('Ordered a 4K monitor');
    expect(memory.shortTerm[0]?.role).toBe('USER');
  });

  /**
   * The distinction the whole feature turns on. A memory that cannot be read must not arrive
   * as one that holds nothing, because the panel would then show an empty state and report a
   * broken demonstration as a working one.
   */
  it('separates a memory it could not read from one holding nothing', async () => {
    respondWith(503, { reason: 'not authorized to perform: ListEvents' });

    await expect(fetchMemory()).rejects.toBeInstanceOf(MemoryUnavailableError);
  });

  it('carries the reason through so the panel can say what went wrong', async () => {
    respondWith(503, { reason: 'not authorized to perform: ListEvents' });

    await expect(fetchMemory()).rejects.toThrow(/ListEvents/);
  });

  it('reports an expired session as such, so the application can return to login', async () => {
    respondWith(401, {});

    await expect(fetchMemory()).rejects.toBeInstanceOf(UnauthenticatedError);
  });
});
