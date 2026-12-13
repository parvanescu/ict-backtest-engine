import type { Signal } from '../api/types';

/** The report that starts following an alert. */
export const ENTRY_CODE = 'RANGE_SWEEP_EVENT';
/** How a followed alert ended. */
export const CLOSING_CODES = ['LEVEL_BROKEN', 'LEVEL_REACHED', 'WINDOW_ENDED', 'DATA_ENDED'];

export interface AlertPair {
  /** 1-based, in entry time order. */
  n: number;
  entry: Signal;
  closing?: Signal;
}

export interface PairedDay {
  /** Every signal, oldest first. */
  signals: Signal[];
  pairs: AlertPair[];
  /** Pair number and role of the signals that belong to a pair, by signal id. */
  roles: Map<number, { n: number; role: 'entry' | 'closing' }>;
}

const time = (signal: Signal): number => (signal.eventTime ? Date.parse(signal.eventTime) : 0);

const windowOf = (signal: Signal): string => String(signal.evidence?.window ?? '');

/** Links each closing report to its entry: same window and instrument, and the entry's time is the closing's reference time. */
const entryKey = (signal: Signal, at: unknown): string => `${windowOf(signal)}|${signal.scope?.[0] ?? ''}|${String(at)}`;

export function pairAlerts(input: Signal[]): PairedDay {
  const signals = [...input].sort((a, b) => time(a) - time(b) || (a.id ?? 0) - (b.id ?? 0));
  const pairs: AlertPair[] = [];
  const byKey = new Map<string, AlertPair>();
  for (const signal of signals) {
    if (signal.code === ENTRY_CODE) {
      const pair: AlertPair = { n: pairs.length + 1, entry: signal };
      pairs.push(pair);
      byKey.set(entryKey(signal, signal.eventTime), pair);
    }
  }
  for (const signal of signals) {
    if (signal.code && CLOSING_CODES.includes(signal.code)) {
      const pair = byKey.get(entryKey(signal, signal.evidence?.referenceTime));
      if (pair && !pair.closing) {
        pair.closing = signal;
      }
    }
  }
  const roles: PairedDay['roles'] = new Map();
  for (const pair of pairs) {
    if (pair.entry.id !== undefined) {
      roles.set(pair.entry.id, { n: pair.n, role: 'entry' });
    }
    if (pair.closing?.id !== undefined) {
      roles.set(pair.closing.id, { n: pair.n, role: 'closing' });
    }
  }
  return { signals, pairs, roles };
}
