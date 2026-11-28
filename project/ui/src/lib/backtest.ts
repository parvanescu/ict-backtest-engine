import type { BacktestDay, BacktestDayStatus, BacktestEvent, BacktestRun, BacktestRunStatus } from '../api/types';

/** A day only moves forward: a late or repeated message must not undo a finished day. */
const DAY_RANK: Record<BacktestDayStatus, number> = {
  RUNNING: 0,
  DONE: 1,
  FAILED: 1,
  CANCELLED: 1,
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

export const isRunning = (run: BacktestRun | null): boolean => run?.status === 'RUNNING';

export function totalBars(day: BacktestDay): number {
  return Object.values(day.bars).reduce((sum, n) => sum + n, 0);
}

/** Rule types that fired on a day, without the symbol list of the key. */
export function firedRules(day: BacktestDay): string[] {
  return Object.keys(day.byRule).map((key) => key.replace(/\[.*]$/, ''));
}
