import { Alert, Badge, Code, Loader, Stack, Table, Text } from '@mantine/core';
import { useEffect, useState } from 'react';
import { fetchDaySignals } from '../api/backtest';
import type { BacktestDay, Signal } from '../api/types';
import { pairAlerts, type AlertPair } from '../lib/alertPairs';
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
        Running this dayâ€¦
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
  const paired = pairAlerts(signals);
  return (
    <Stack gap="sm">
      {paired.pairs.length > 0 && <PairTable pairs={paired.pairs} />}
      <Table withRowBorders={false} verticalSpacing={2} fz="xs">
        <Table.Thead>
          <Table.Tr>
            <Table.Th w={80}>NY time</Table.Th>
            <Table.Th w={90}>Pair</Table.Th>
            <Table.Th w={60}>Window</Table.Th>
            <Table.Th>Code</Table.Th>
            <Table.Th w={110}>Instrument</Table.Th>
            <Table.Th>Evidence</Table.Th>
          </Table.Tr>
        </Table.Thead>
        <Table.Tbody>
          {paired.signals.map((signal) => {
            const role = signal.id === undefined ? undefined : paired.roles.get(signal.id);
            const color = role?.role === 'entry' ? COLORS.open : role ? outcomeColor(signal.code) : 'transparent';
            return (
              <Table.Tr key={signal.id} style={{ borderLeft: `3px solid ${color}`, background: role ? `${color}1f` : undefined }}>
                <Table.Td ff="monospace" c={COLORS.muted}>
                  {clock(signal.eventTime)}
                </Table.Td>
                <Table.Td>
                  {role && (
                    <Badge size="xs" variant="light" color={role.role === 'entry' ? 'blue' : outcomeBadge(signal.code)}>
                      #{role.n} {role.role}
                    </Badge>
                  )}
                </Table.Td>
                <Table.Td ff="monospace">{String(signal.evidence?.window ?? '')}</Table.Td>
                <Table.Td ff="monospace">{signal.code}</Table.Td>
                <Table.Td>{signal.scope?.join(', ') ?? '—'}</Table.Td>
                <Table.Td>
                  {signal.evidence ? <Code fz="xs">{JSON.stringify(signal.evidence)}</Code> : null}
                </Table.Td>
              </Table.Tr>
            );
          })}
        </Table.Tbody>
      </Table>
    </Stack>
  );
}

const clock = (iso?: string): string => (iso ? formatNyTime(Date.parse(iso) / 1000) : '—');

function outcomeColor(code?: string): string {
  return code === 'LEVEL_BROKEN' ? COLORS.low : code === 'LEVEL_REACHED' ? COLORS.high : COLORS.muted;
}

function outcomeBadge(code?: string): string {
  return code === 'LEVEL_BROKEN' ? 'red' : code === 'LEVEL_REACHED' ? 'teal' : 'gray';
}

/** One row per entry with how it ended, so a day reads as entry then closing. */
function PairTable({ pairs }: { pairs: AlertPair[] }) {
  return (
    <Table withRowBorders={false} verticalSpacing={2} fz="xs" highlightOnHover>
      <Table.Thead>
        <Table.Tr>
          <Table.Th w={40}>#</Table.Th>
          <Table.Th w={60}>Window</Table.Th>
          <Table.Th w={80}>Instrument</Table.Th>
          <Table.Th>Entry</Table.Th>
          <Table.Th>Closing</Table.Th>
          <Table.Th w={80}>After</Table.Th>
        </Table.Tr>
      </Table.Thead>
      <Table.Tbody>
        {pairs.map(({ n, entry, closing }) => {
          const reference = entry.evidence?.target as Record<string, unknown> | undefined;
          const price = closing?.evidence?.referencePrice ?? reference?.low ?? reference?.high;
          const seconds = closing?.eventTime && entry.eventTime ? (Date.parse(closing.eventTime) - Date.parse(entry.eventTime)) / 1000 : null;
          return (
            <Table.Tr key={n}>
              <Table.Td>{n}</Table.Td>
              <Table.Td ff="monospace">{String(entry.evidence?.window ?? '')}</Table.Td>
              <Table.Td>{entry.scope?.join(', ')}</Table.Td>
              <Table.Td>
                <Badge size="xs" variant="light" color="blue" mr={6}>
                  entry
                </Badge>
                {clock(entry.eventTime)}
                {price !== undefined ? ` · price ${String(price)}` : ''}
              </Table.Td>
              <Table.Td>
                {closing ? (
                  <>
                    <Badge size="xs" variant="light" color={outcomeBadge(closing.code)} mr={6}>
                      {closing.code}
                    </Badge>
                    {clock(closing.eventTime)}
                    {closing.evidence?.level !== undefined ? ` · ${String(closing.evidence.level)} ${String(closing.evidence.levelPrice)}` : ''}
                    {closing.evidence?.price !== undefined ? ` · price ${String(closing.evidence.price)}` : ''}
                  </>
                ) : (
                  <Text size="xs" c="dimmed">
                    still open
                  </Text>
                )}
              </Table.Td>
              <Table.Td ff="monospace" c={COLORS.muted}>
                {seconds === null ? '—' : `${Math.round(seconds)} s`}
              </Table.Td>
            </Table.Tr>
          );
        })}
      </Table.Tbody>
    </Table>
  );
}
