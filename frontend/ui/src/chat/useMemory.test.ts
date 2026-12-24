import { act, renderHook, waitFor } from '@testing-library/react';
import { afterAll, afterEach, beforeAll, describe, expect, it, jest, mock } from 'bun:test';
import * as memoryModule from '../api/memory';
import { MemoryUnavailableError, type Memory } from '../api/memory';
import { UnauthenticatedError } from '../api/client';
import { useMemory } from './useMemory';

const emptyMemory: Memory = {
  actorId: 'CUST001',
  sessionId: 'conversation-1',
  longTerm: [],
  shortTerm: [],
};

const fetchMemory = jest.fn();

/**
 * mock.module patches the module registry for the whole process: bun:test runs every file in
 * one runtime, where Vitest gave each file its own. So the swap is made when this file's tests
 * begin rather than while it is being loaded - by which time every other file has loaded and
 * captured the real module - and undone when they end. The real exports are snapshotted here,
 * before any mocking, because the namespace object itself follows the mock once applied.
 */
const realMemory = { ...memoryModule };

beforeAll(() => {
  mock.module('../api/memory', () => ({ ...realMemory, fetchMemory }));
});

afterAll(() => {
  mock.module('../api/memory', () => realMemory);
});

afterEach(() => {
  fetchMemory.mockReset();
});

describe('useMemory', () => {
  /**
   * Nothing is read until the panel is opened. Reading on mount would spend two AWS calls per
   * sign-in for a panel most sessions never open.
   */
  it('reads nothing while the panel is shut', () => {
    renderHook(() => useMemory({ open: false, onSessionExpired: jest.fn() }));

    expect(fetchMemory).not.toHaveBeenCalled();
  });

  it('reads what memory holds when the panel is opened', async () => {
    fetchMemory.mockResolvedValue(emptyMemory);

    const { result } = renderHook(() => useMemory({ open: true, onSessionExpired: jest.fn() }));

    await waitFor(() => expect(result.current.memory).toEqual(emptyMemory));
  });

  it('says it is loading until the answer arrives', async () => {
    fetchMemory.mockResolvedValue(emptyMemory);

    const { result } = renderHook(() => useMemory({ open: true, onSessionExpired: jest.fn() }));

    expect(result.current.loading).toBe(true);
    await waitFor(() => expect(result.current.loading).toBe(false));
  });

  /**
   * Extraction happens in the background after a turn, so the way to watch a fact appear is to
   * ask again -- and the second answer has to replace the first.
   */
  it('reads again on refresh', async () => {
    const withAFact: Memory = {
      ...emptyMemory,
      longTerm: [
        {
          strategy: 'FactExtractor',
          type: 'SEMANTIC',
          namespace: '/facts/CUST001',
          records: [{ id: 'record-1', text: 'Ordered a 4K monitor', categories: [], createdAt: '2026-08-10T14:02:00Z' }],
        },
      ],
    };
    fetchMemory.mockResolvedValueOnce(emptyMemory).mockResolvedValueOnce(withAFact);

    const { result } = renderHook(() => useMemory({ open: true, onSessionExpired: jest.fn() }));
    await waitFor(() => expect(result.current.memory).toEqual(emptyMemory));

    await act(async () => {
      await result.current.refresh();
    });

    expect(result.current.memory).toEqual(withAFact);
  });

  /**
   * Extraction lands in the background some time after a turn, so an open panel keeps asking
   * rather than waiting for someone to press Refresh.
   */
  it('reads again every ten seconds while the panel is open', async () => {
    jest.useFakeTimers();
    try {
      fetchMemory.mockResolvedValue(emptyMemory);

      const { result } = renderHook(() => useMemory({ open: true, onSessionExpired: jest.fn() }));
      await act(async () => {});
      expect(fetchMemory).toHaveBeenCalledTimes(1);
      expect(result.current.memory).toEqual(emptyMemory);

      await act(async () => {
        jest.advanceTimersByTime(9_999);
      });
      expect(fetchMemory).toHaveBeenCalledTimes(1);

      await act(async () => {
        jest.advanceTimersByTime(1);
      });
      expect(fetchMemory).toHaveBeenCalledTimes(2);

      await act(async () => {
        jest.advanceTimersByTime(10_000);
      });
      expect(fetchMemory).toHaveBeenCalledTimes(3);
    } finally {
      jest.useRealTimers();
    }
  });

  it('stops reading once the panel is shut', async () => {
    jest.useFakeTimers();
    try {
      fetchMemory.mockResolvedValue(emptyMemory);

      const { rerender } = renderHook(({ open }) => useMemory({ open, onSessionExpired: jest.fn() }), {
        initialProps: { open: true },
      });
      await act(async () => {});
      expect(fetchMemory).toHaveBeenCalledTimes(1);

      rerender({ open: false });
      await act(async () => {
        jest.advanceTimersByTime(30_000);
      });

      expect(fetchMemory).toHaveBeenCalledTimes(1);
    } finally {
      jest.useRealTimers();
    }
  });

  /**
   * Reported as its own state rather than as an empty memory. The panel renders the two
   * differently, which is the whole point of the endpoint answering 503 with a reason.
   */
  it('reports a memory it could not read, with the reason', async () => {
    fetchMemory.mockRejectedValue(new MemoryUnavailableError('not authorized to perform: ListEvents'));

    const { result } = renderHook(() => useMemory({ open: true, onSessionExpired: jest.fn() }));

    await waitFor(() => expect(result.current.unavailable).toMatch(/ListEvents/));
    expect(result.current.memory).toBeNull();
  });

  it('hands an expired session back to the application rather than showing it in the panel', async () => {
    const onSessionExpired = jest.fn();
    fetchMemory.mockRejectedValue(new UnauthenticatedError());

    renderHook(() => useMemory({ open: true, onSessionExpired }));

    await waitFor(() => expect(onSessionExpired).toHaveBeenCalled());
  });
});
