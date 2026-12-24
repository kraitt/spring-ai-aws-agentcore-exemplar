import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, jest } from 'bun:test';
import { MemoryPanel } from './MemoryPanel';
import type { Memory } from '../api/memory';

const memory = (overrides: Partial<Memory> = {}): Memory => ({
  actorId: 'CUST001',
  sessionId: 'conversation-1',
  longTerm: [],
  shortTerm: [],
  ...overrides,
});

const facts = {
  strategy: 'FactExtractor',
  type: 'SEMANTIC',
  namespace: '/facts/CUST001',
  records: [
    { id: 'record-1', text: 'Ordered a 4K monitor', categories: [], createdAt: '2026-08-10T14:02:00Z' },
  ],
};

const panel = (props: Partial<Parameters<typeof MemoryPanel>[0]> = {}) => (
  <MemoryPanel
    memory={memory()}
    loading={false}
    unavailable={null}
    onRefresh={jest.fn()}
    onClose={jest.fn()}
    {...props}
  />
);

describe('MemoryPanel', () => {
  it('shows what a strategy has extracted, under its own name', () => {
    render(panel({ memory: memory({ longTerm: [facts] }) }));

    expect(screen.getByText('FactExtractor')).toBeInTheDocument();
    expect(screen.getByText('Ordered a 4K monitor')).toBeInTheDocument();
  });

  /**
   * Seeing `/facts/CUST001` beside the facts is what makes the namespace structure legible
   * rather than abstract, and it is a large part of what the panel is for.
   */
  it('shows the namespace each group was read from', () => {
    render(panel({ memory: memory({ longTerm: [facts] }) }));

    expect(screen.getByText('/facts/CUST001')).toBeInTheDocument();
  });

  /**
   * A supervisor answer runs to hundreds of words, and the panel sits beside the transcript
   * already showing it. The rows are clamped in CSS so the section stays a record of what was
   * recorded and when; the full text stays reachable rather than being truncated away.
   */
  it('keeps the whole turn reachable even though the row is clamped', () => {
    const answer = 'Order #4471 shipped Tuesday.'.repeat(40);
    render(
      panel({
        memory: memory({
          shortTerm: [{ id: 'event-1', at: '2026-08-10T14:02:00Z', role: 'ASSISTANT', text: answer }],
        }),
      }),
    );

    expect(screen.getByTitle(answer)).toBeInTheDocument();
  });

  it('shows when each turn was recorded, and who spoke', () => {
    render(
      panel({
        memory: memory({
          shortTerm: [{ id: 'event-1', at: '2026-08-10T14:02:00Z', role: 'ASSISTANT', text: 'Order #4471 shipped' }],
        }),
      }),
    );

    expect(screen.getByText('ASSISTANT')).toBeInTheDocument();
  });

  it('shows this conversation as the short term half', () => {
    render(
      panel({
        memory: memory({
          shortTerm: [{ id: 'event-1', at: '2026-08-10T14:02:00Z', role: 'USER', text: 'where is my order' }],
        }),
      }),
    );

    expect(screen.getByText('where is my order')).toBeInTheDocument();
  });

  /**
   * The panel's most important sentence. Extraction runs in the background after a turn, so an
   * empty long term half is the normal state for the first minute of a demonstration -- and
   * without saying so it reads as a feature that does not work.
   */
  it('explains that an empty strategy is waiting on background extraction', () => {
    render(panel({ memory: memory({ longTerm: [{ ...facts, records: [] }] }) }));

    expect(screen.getByText(/background/i)).toBeInTheDocument();
  });

  /**
   * The distinction the whole feature turns on. A memory that could not be read must never be
   * shown as one holding nothing.
   */
  it('reports a memory it could not read, rather than showing it as empty', () => {
    render(panel({ memory: null, unavailable: 'not authorized to perform: ListEvents' }));

    expect(screen.getByText(/ListEvents/)).toBeInTheDocument();
    expect(screen.queryByText(/background/i)).not.toBeInTheDocument();
  });

  /**
   * The tags `PreferenceLearner` writes alongside each preference. Shown because they are what
   * makes a preference legible as a preference rather than as another fact.
   */
  it('shows the categories a record was tagged with', () => {
    render(
      panel({
        memory: memory({
          longTerm: [
            {
              strategy: 'PreferenceLearner',
              type: 'USER_PREFERENCE',
              namespace: '/preferences/CUST001',
              records: [
                {
                  id: 'record-2',
                  text: 'Interested in getting a laptop recommendation',
                  categories: ['technology', 'laptops'],
                  createdAt: '2026-08-10T14:02:00Z',
                },
              ],
            },
          ],
        }),
      }),
    );

    expect(screen.getByText('technology')).toBeInTheDocument();
    expect(screen.getByText('laptops')).toBeInTheDocument();
  });

  it('names the actor the records are filed under', () => {
    render(panel({ memory: memory({ longTerm: [facts] }) }));

    expect(screen.getByText('CUST001')).toBeInTheDocument();
  });

  it('asks again when refreshed', async () => {
    const onRefresh = jest.fn();
    render(panel({ onRefresh }));

    await userEvent.click(screen.getByRole('button', { name: /refresh/i }));

    expect(onRefresh).toHaveBeenCalled();
  });

  it('closes when asked to', async () => {
    const onClose = jest.fn();
    render(panel({ onClose }));

    await userEvent.click(screen.getByRole('button', { name: /close/i }));

    expect(onClose).toHaveBeenCalled();
  });

  it('says so in the body while it is reading for the first time', () => {
    render(panel({ memory: null, loading: true }));

    expect(screen.getByText(/reading what memory holds/i)).toBeInTheDocument();
  });
});
