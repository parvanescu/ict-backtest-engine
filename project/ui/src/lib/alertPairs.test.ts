import { describe, expect, it } from 'vitest';
import type { Signal } from '../api/types';
import { pairAlerts } from './alertPairs';

const entry = (id: number, symbol: string, at: string, window = '3-4'): Signal => ({
  id,
  ruleKey: 'R',
  kind: 'REPORT',
  code: 'RANGE_SWEEP_EVENT',
  scope: [symbol],
  eventTime: at,
  evidence: { window },
});

const closing = (id: number, symbol: string, at: string, since: string, window = '3-4', code = 'LEVEL_BROKEN'): Signal => ({
  id,
  ruleKey: 'R',
  kind: 'REPORT',
  code,
  scope: [symbol],
  eventTime: at,
  evidence: { window, referenceTime: since },
});

describe('pairAlerts', () => {
  it('links a closing to the entry of the same window, instrument and time, whatever the order', () => {
    const e1 = entry(1, 'ES', '2026-10-12T14:12:40Z');
    const e2 = entry(2, 'ES', '2026-10-12T14:12:40Z', '2-3');
    const c2 = closing(4, 'ES', '2026-10-12T14:20:00Z', '2026-10-12T14:12:40Z', '2-3', 'LEVEL_REACHED');
    const c1 = closing(3, 'ES', '2026-10-12T14:15:00Z', '2026-10-12T14:12:40Z');

    const day = pairAlerts([c2, e2, c1, e1]);

    expect(day.pairs.map((p) => [p.entry.id, p.closing?.id])).toEqual([
      [1, 3],
      [2, 4],
    ]);
    expect(day.signals.map((s) => s.id)).toEqual([1, 2, 3, 4]);
    expect(day.roles.get(3)).toEqual({ n: 1, role: 'closing' });
    expect(day.roles.get(2)).toEqual({ n: 2, role: 'entry' });
  });

  it('leaves an entry without a closing open and ignores a closing without an entry', () => {
    const day = pairAlerts([entry(1, 'NQ', '2026-10-12T14:12:40Z'), closing(2, 'YM', '2026-10-12T14:30:00Z', '2026-10-12T14:00:00Z')]);

    expect(day.pairs).toHaveLength(1);
    expect(day.pairs[0].closing).toBeUndefined();
    expect(day.roles.has(2)).toBe(false);
  });
});
