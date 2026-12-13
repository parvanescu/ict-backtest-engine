/** A message on /topic/bars/{symbol}, and an element of GET /api/bars. */
export interface BarMessage {
  type: 'BAR' | 'ERROR';
  symbol?: string;
  /** ISO-8601 UTC start of the 1-second bar. */
  time?: string;
  open?: number;
  high?: number;
  low?: number;
  close?: number;
  volume?: number;
  message?: string;
}

export interface BarHistory {
  symbol: string;
  tradingDay: string | null;
  bars: BarMessage[];
}

/** A bar as the chart uses it. */
export interface Bar {
  /** Bar start, UTC epoch seconds. */
  time: number;
  open: number;
  high: number;
  low: number;
  close: number;
  volume: number;
}

export type SignalKind = 'REPORT' | 'STATUS' | 'ERROR';
/** Code of the report a Sequence range sweep emits for the instrument it fired from. */
export const RANGE_SWEEP_EVENT = 'RANGE_SWEEP_EVENT';
/** Code of the report for an instrument that was checked after a break and did not qualify; same evidence. */
export const RANGE_SWEEP_NO_EVENT = 'RANGE_SWEEP_NO_EVENT';
export type DayStatus = 'UNKNOWN' | 'VALID' | 'INVALID_WINDOW';

/** A message on /topic/signals/{ruleKey}, and an element of GET /api/signals. */
export interface Signal {
  id?: number;
  ruleKey: string;
  rule?: string;
  kind: SignalKind;
  code?: string;
  level?: string;
  scope?: string[];
  /** ISO-8601 UTC time of the bar that produced it. */
  eventTime?: string;
  evidence?: Record<string, unknown>;
  message?: string;
}

export interface SignalHistory {
  ruleKey: string;
  dayStatus: DayStatus;
  tradingDay: string | null;
  signals: Signal[];
}

export type BacktestDayStatus = 'RUNNING' | 'DONE' | 'FAILED' | 'CANCELLED';
export type BacktestRunStatus = 'RUNNING' | 'DONE' | 'CANCELLED' | 'FAILED';

/** The parent row of a backtested day; days appear as the history provider sends them. */
export interface BacktestDay {
  /** Trading day, ISO date. */
  day: string;
  status: BacktestDayStatus;
  /** Bars processed per symbol. */
  bars: Record<string, number>;
  signals: number;
  reports: number;
  /** Signals per rule key. */
  byRule: Record<string, number>;
  /** ISO-8601 UTC time of the bar behind the first signal. */
  firstSignal?: string;
  durationMs: number;
  /** Symbols the provider sent no bar for on this day; the rules cannot judge the day without them. */
  missing?: string[];
  error?: string;
}

export interface BacktestClosing {
  type: string;
  params: Record<string, number>;
}

export interface BacktestConfig {
  symbols: string[];
  rules: string[];
  /** How fired alerts are followed; absent to leave them as they are. */
  closing?: BacktestClosing;
  /** Weekday name (MONDAY...) to the quarters its range watch uses (one or several); a missing day uses 3-4, an empty list skips it. */
  windows?: Record<string, string[]>;
}

export interface BacktestRun {
  runId: string;
  config: BacktestConfig;
  status: BacktestRunStatus;
  startedAt: string;
  finishedAt?: string;
  error?: string;
  days: BacktestDay[];
}

/** A message on /topic/backtests/{runId}: a changed day, the new run status, or both. */
export interface BacktestEvent {
  runId: string;
  status?: BacktestRunStatus;
  error?: string;
  day?: BacktestDay;
}

export interface BacktestCatalog {
  available: boolean;
  rules: { type: string; minSymbols: number }[];
  closing: { type: string; description: string }[];
  /** Window labels a day can use, e.g. 1-2, 2-3, 3-4. */
  windows: string[];
}
