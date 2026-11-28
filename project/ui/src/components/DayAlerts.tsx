import { Alert, Code, Loader, Table, Text } from '@mantine/core';
import { useEffect, useState } from 'react';
import { fetchDaySignals } from '../api/backtest';
import type { BacktestDay, Signal } from '../api/types';
import { formatNyTime } from '../lib/time';
import { COLORS } from '../theme';

/** The detail rows of a day: every signal the rules emitted, in the order they were emitted. */
export function DayAlerts({ runId, day }: { runId: string; day: BacktestDay }) {
  const [signals, setSignals] = useState<Signal[] | null>(null);
  const [error, setError] = useState<string | null>(null);
  const settled = day.status !== 'RUNNING';

  useEffect(() => {
    if (!settled) {
      return;
    }
    const controller = new AbortController();
    setError(null);
    fetchDaySignals(runId, day.day, controller.signal)
      .then(setSignals)
      .catch((failure: unknown) => {
        if (!controller.signal.aborted) {
          setError(failure instanceof Error ? failure.message : String(failure));
        }
      });
    return () => controller.abort();
  }, [runId, day.day, settled, day.signals]);

  if (!settled) {
    return (
      <Text size="sm" c="dimmed">
        Running this day…
      </Text>
    );
  }
  if (day.error) {
    return (
      <Alert color="red" variant="light" title="Day failed">
        {day.error}
      </Alert>
    );
  }
  if (error) {
    return (
      <Alert color="red" variant="light" title="Alerts unavailable">
        {error}
      </Alert>
    );
  }
  if (!signals) {
    return <Loader size="xs" />;
  }
  if (signals.length === 0) {
    return (
      <Text size="sm" c="dimmed">
        {day.missing && day.missing.length > 0
          ? `The rules emitted nothing: no bars were sent for ${day.missing.join(', ')}`
          : 'The rules emitted nothing this day'}
      </Text>
    );
  }
  return (
    <Table withRowBorders={false} verticalSpacing={2} fz="xs">
      <Table.Thead>
        <Table.Tr>
          <Table.Th w={80}>NY time</Table.Th>
          <Table.Th w={80}>Kind</Table.Th>
          <Table.Th>Code</Table.Th>
          <Table.Th w={110}>Instrument</Table.Th>
          <Table.Th w={90}>Level</Table.Th>
          <Table.Th>Evidence</Table.Th>
        </Table.Tr>
      </Table.Thead>
      <Table.Tbody>
        {signals.map((signal) => (
          <Table.Tr key={signal.id}>
            <Table.Td ff="monospace" c={COLORS.muted}>
              {signal.eventTime ? formatNyTime(Date.parse(signal.eventTime) / 1000) : '—'}
            </Table.Td>
            <Table.Td>{signal.kind}</Table.Td>
            <Table.Td ff="monospace">{signal.code}</Table.Td>
            <Table.Td>{signal.scope?.join(', ') ?? '—'}</Table.Td>
            <Table.Td>{signal.level ?? '—'}</Table.Td>
            <Table.Td>
              {signal.evidence ? <Code fz="xs">{JSON.stringify(signal.evidence)}</Code> : null}
            </Table.Td>
          </Table.Tr>
        ))}
      </Table.Tbody>
    </Table>
  );
}
