import { describe, expect, it } from 'vitest';
import type { BacktestDay, BacktestRun } from '../api/types';
import { applyEvent, mergeRun } from './backtest';

const day = (date: string, status: BacktestDay['status'], signals = 0): BacktestDay => ({
  day: date,
  status,
  bars: {},
  signals,
  reports: signals,
  byRule: {},
  durationMs: 0,
});

const run = (days: BacktestDay[], status: BacktestRun['status'] = 'RUNNING'): BacktestRun => ({
  runId: 'r1',
  config: { symbols: ['ES'], rules: ['X'] },
  status,
  startedAt: '2026-11-28T10:00:00Z',
  days,
});

describe('applyEvent', () => {
  it('replaces the matching day and keeps the others', () => {
    const result = applyEvent(run([day('2026-10-12', 'RUNNING'), day('2026-10-13', 'RUNNING')]), {
      runId: 'r1',
      day: day('2026-10-12', 'DONE', 3),
    });
    expect(result.days.map((d) => d.status)).toEqual(['DONE', 'RUNNING']);
    expect(result.days[0].signals).toBe(3);
  });

  it('never moves a finished day back', () => {
    const result = applyEvent(run([day('2026-10-12', 'DONE', 3)]), { runId: 'r1', day: day('2026-10-12', 'RUNNING') });
    expect(result.days[0].status).toBe('DONE');
  });

  it('ignores another run and does not reopen a finished run', () => {
    const finished = run([], 'DONE');
    expect(applyEvent(finished, { runId: 'other', status: 'FAILED' })).toBe(finished);
    expect(applyEvent(finished, { runId: 'r1', status: 'RUNNING' }).status).toBe('DONE');
    expect(applyEvent(run([]), { runId: 'r1', status: 'CANCELLED' }).status).toBe('CANCELLED');
  });

  it('adds a day it has not seen yet, in date order: days appear as the provider sends them', () => {
    const result = applyEvent(run([day('2026-10-13', 'DONE')]), { runId: 'r1', day: day('2026-10-12', 'DONE') });
    expect(result.days.map((d) => d.day)).toEqual(['2026-10-12', '2026-10-13']);
  });
});

describe('mergeRun', () => {
  it('keeps the further-along version of each day', () => {
    const current = run([day('2026-10-12', 'DONE', 2), day('2026-10-13', 'RUNNING')]);
    const fetched = run([day('2026-10-12', 'RUNNING'), day('2026-10-13', 'DONE', 5)]);
    const merged = mergeRun(current, fetched);
    expect(merged.days.map((d) => [d.status, d.signals])).toEqual([
      ['DONE', 2],
      ['DONE', 5],
    ]);
  });
});
