import { describe, expect, it } from 'vitest';
import type { BacktestDay, BacktestRun } from '../api/types';
import { applyEvent, mergeRun, presetEnd, progress, RANGE_PRESETS } from './backtest';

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
  config: { from: '2026-10-12', to: '2026-10-13', symbols: ['ES'], rules: ['X'] },
  status,
  startedAt: '2026-11-28T10:00:00Z',
  days,
});

describe('applyEvent', () => {
  it('replaces the matching day and keeps the others', () => {
    const result = applyEvent(run([day('2026-10-12', 'PENDING'), day('2026-10-13', 'PENDING')]), {
      runId: 'r1',
      day: day('2026-10-12', 'DONE', 3),
    });
    expect(result.days.map((d) => d.status)).toEqual(['DONE', 'PENDING']);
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

  it('adds an unknown day in date order', () => {
    const result = applyEvent(run([day('2026-10-13', 'PENDING')]), { runId: 'r1', day: day('2026-10-12', 'DONE') });
    expect(result.days.map((d) => d.day)).toEqual(['2026-10-12', '2026-10-13']);
  });
});

describe('mergeRun', () => {
  it('keeps the further-along version of each day', () => {
    const current = run([day('2026-10-12', 'DONE', 2), day('2026-10-13', 'PENDING')]);
    const fetched = run([day('2026-10-12', 'RUNNING'), day('2026-10-13', 'DONE', 5)]);
    const merged = mergeRun(current, fetched);
    expect(merged.days.map((d) => [d.status, d.signals])).toEqual([
      ['DONE', 2],
      ['DONE', 5],
    ]);
  });
});

describe('progress', () => {
  it('counts the days that are over', () => {
    expect(progress(run([day('a', 'DONE'), day('b', 'NO_DATA'), day('c', 'RUNNING'), day('d', 'PENDING')]))).toBe(0.5);
    expect(progress(run([]))).toBe(0);
  });
});

describe('presetEnd', () => {
  const [day, week, month, quarter, half] = RANGE_PRESETS;
  it('ends 1 day on the same day and 1 week after 7 calendar days', () => {
    expect(presetEnd('2026-10-12', day)).toBe('2026-10-12');
    expect(presetEnd('2026-10-12', week)).toBe('2026-10-18');
  });
  it('ends N months the day before the same date N months later', () => {
    expect(presetEnd('2026-10-12', month)).toBe('2026-11-11');
    expect(presetEnd('2026-10-12', quarter)).toBe('2027-01-11');
    expect(presetEnd('2026-10-12', half)).toBe('2027-04-11');
  });
  it('clamps to the end of a shorter month and crosses a year', () => {
    expect(presetEnd('2026-08-31', month)).toBe('2026-09-29');
    expect(presetEnd('2026-12-01', month)).toBe('2026-12-31');
    expect(presetEnd('2026-11-15', quarter)).toBe('2027-02-14');
  });
});
