import type { BacktestDay, BacktestDayStatus, BacktestEvent, BacktestRun, BacktestRunStatus } from '../api/types';

/** A day only moves forward: a late or repeated message must not undo a finished day. */
const DAY_RANK: Record<BacktestDayStatus, number> = {
  PENDING: 0,
  RUNNING: 1,
  DONE: 2,
  NO_DATA: 2,
  FAILED: 2,
  SKIPPED: 2,
};

const isFinalRun = (status: BacktestRunStatus) => status !== 'RUNNING';

/** The day to keep when two versions of the same row meet (an event and a fetched run). */
export function newerDay(current: BacktestDay, incoming: BacktestDay): BacktestDay {
  return DAY_RANK[incoming.status] < DAY_RANK[current.status] ? current : incoming;
}

/** Applies one progress message to a run. Days are matched by date; an unknown day is added in date order. */
export function applyEvent(run: BacktestRun, event: BacktestEvent): BacktestRun {
  if (event.runId !== run.runId) {
    return run;
  }
  let days = run.days;
  if (event.day) {
    const incoming = event.day;
    const index = days.findIndex((d) => d.day === incoming.day);
    days =
      index < 0
        ? [...days, incoming].sort((a, b) => a.day.localeCompare(b.day))
        : days.map((d, i) => (i === index ? newerDay(d, incoming) : d));
  }
  const status = event.status && (!isFinalRun(run.status) || isFinalRun(event.status)) ? event.status : run.status;
  return { ...run, days, status, error: event.error ?? run.error };
}

/** Merges a freshly fetched run into the one on screen, keeping whichever version of each day is further along. */
export function mergeRun(current: BacktestRun, fetched: BacktestRun): BacktestRun {
  const byDay = new Map(current.days.map((d) => [d.day, d]));
  for (const day of fetched.days) {
    const existing = byDay.get(day.day);
    byDay.set(day.day, existing ? newerDay(existing, day) : day);
  }
  const status = isFinalRun(current.status) && !isFinalRun(fetched.status) ? current.status : fetched.status;
  return {
    ...fetched,
    status,
    days: [...byDay.values()].sort((a, b) => a.day.localeCompare(b.day)),
  };
}

/** Days that are over, of all days (0 to 1). */
export function progress(run: BacktestRun): number {
  if (run.days.length === 0) {
    return 0;
  }
  return run.days.filter((d) => DAY_RANK[d.status] >= 2).length / run.days.length;
}

export const isRunning = (run: BacktestRun | null): boolean => run?.status === 'RUNNING';

export function totalBars(day: BacktestDay): number {
  return Object.values(day.bars).reduce((sum, n) => sum + n, 0);
}

/** Rule types that fired on a day, without the symbol list of the key. */
export function firedRules(day: BacktestDay): string[] {
  return Object.keys(day.byRule).map((key) => key.replace(/\[.*]$/, ''));
}

export const RANGE_PRESETS = [
  { label: '1 day', days: 1, months: 0 },
  { label: '1 week', days: 7, months: 0 },
  { label: '1 month', days: 0, months: 1 },
  { label: '3 months', days: 0, months: 3 },
  { label: '6 months', days: 0, months: 6 },
] as const;

/**
 * The last day of a range that starts on {@code from} (ISO date) and covers the preset: 1 day ends the same day, 1 week
 * is 7 calendar days, N months end the day before the same date N months later (clamped to the month's end).
 */
export function presetEnd(from: string, preset: { days: number; months: number }): string {
  const [year, month, day] = from.split('-').map(Number);
  const start = new Date(Date.UTC(year, month - 1, day));
  if (preset.months > 0) {
    const target = new Date(Date.UTC(year, month - 1 + preset.months, 1));
    const lastOfTarget = new Date(Date.UTC(target.getUTCFullYear(), target.getUTCMonth() + 1, 0)).getUTCDate();
    target.setUTCDate(Math.min(day, lastOfTarget));
    target.setUTCDate(target.getUTCDate() - 1);
    return target.toISOString().slice(0, 10);
  }
  start.setUTCDate(start.getUTCDate() + preset.days - 1);
  return start.toISOString().slice(0, 10);
}
