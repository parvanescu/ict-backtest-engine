import { ActionIcon, Alert, Badge, Button, Group, Progress, Stack, Table, Text } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { Fragment, useState } from 'react';
import type { BacktestDay, BacktestDayStatus } from '../api/types';
import { useBacktest } from '../hooks/useBacktest';
import { firedRules, totalBars } from '../lib/backtest';
import { formatNyTime } from '../lib/time';
import { COLORS } from '../theme';
import { BacktestConfigModal } from './BacktestConfigModal';
import { DayAlerts } from './DayAlerts';

const DAY_COLOR: Record<BacktestDayStatus, string> = {
  RUNNING: 'blue',
  DONE: 'teal',
  FAILED: 'red',
  CANCELLED: 'yellow',
};

const COLUMNS = 8;

/** One row per backtested day; opening a row shows the alerts of that day. */
export function BacktestScreen() {
  const { run, error, starting, running, start, cancel } = useBacktest();
  const [configOpened, config] = useDisclosure(false);
  const [open, setOpen] = useState<Set<string>>(new Set());

  const toggle = (day: string) =>
    setOpen((current) => {
      const next = new Set(current);
      if (!next.delete(day)) {
        next.add(day);
      }
      return next;
    });

  return (
    <Stack gap="sm">
      <Group justify="space-between">
        <Group gap="xs">
          <Button onClick={config.open} loading={starting} disabled={running}>
            Settings
          </Button>
          {running && (
            <Button variant="default" onClick={cancel}>
              Cancel
            </Button>
          )}
        </Group>
        {run && (
          <Group gap="xs">
            <Text size="sm" c="dimmed">
              {run.config.rules.join(', ')} on {run.config.symbols.join(', ')}
            </Text>
            <Badge color={run.status === 'FAILED' ? 'red' : run.status === 'RUNNING' ? 'blue' : 'teal'} variant="light">
              {run.status}
            </Badge>
          </Group>
        )}
      </Group>

      {running && <Progress value={100} animated size="xs" />}
      {error && (
        <Alert color="red" variant="light" title="Backtest">
          {error}
        </Alert>
      )}
      {run?.error && (
        <Alert color="red" variant="light" title="The run stopped">
          {run.error}
        </Alert>
      )}

      {!run ? (
        <Text c="dimmed" size="sm">
          No backtest yet. Open the settings, choose the rules and instruments, and press Apply: the days are the ones
          the history provider sends.
        </Text>
      ) : (
        run.days.length === 0 ? (
          <Text c="dimmed" size="sm">
            {running ? 'Waiting for the first day from the history provider…' : 'The history provider sent no days.'}
          </Text>
        ) : (
        <Table highlightOnHover verticalSpacing={4} style={{ background: COLORS.panel }}>
          <Table.Thead>
            <Table.Tr>
              <Table.Th w={36} />
              <Table.Th>Trading day</Table.Th>
              <Table.Th>Status</Table.Th>
              <Table.Th ta="right">Bars</Table.Th>
              <Table.Th ta="right">Alerts</Table.Th>
              <Table.Th>Rules that fired</Table.Th>
              <Table.Th>First alert (NY)</Table.Th>
              <Table.Th ta="right">Time</Table.Th>
            </Table.Tr>
          </Table.Thead>
          <Table.Tbody>
            {run.days.map((day) => (
              <DayRows
                key={day.day}
                runId={run.runId}
                day={day}
                expanded={open.has(day.day)}
                onToggle={() => toggle(day.day)}
              />
            ))}
          </Table.Tbody>
        </Table>
        )
      )}

      <BacktestConfigModal opened={configOpened} onClose={config.close} onApply={start} />
    </Stack>
  );
}

function DayRows({
  runId,
  day,
  expanded,
  onToggle,
}: {
  runId: string;
  day: BacktestDay;
  expanded: boolean;
  onToggle(): void;
}) {
  return (
    <Fragment>
      <Table.Tr onClick={onToggle} style={{ cursor: 'pointer' }}>
        <Table.Td>
          <ActionIcon variant="subtle" size="sm" aria-label={expanded ? 'Hide alerts' : 'Show alerts'}>
            {expanded ? '▾' : '▸'}
          </ActionIcon>
        </Table.Td>
        <Table.Td ff="monospace">{day.day}</Table.Td>
        <Table.Td>
          <Group gap={6}>
            <Badge color={DAY_COLOR[day.status]} variant="light" size="sm">
              {day.status}
            </Badge>
            {day.missing && day.missing.length > 0 && (
              <Badge color="orange" variant="light" size="sm" title="No bars were sent for these instruments">
                No bars: {day.missing.join(', ')}
              </Badge>
            )}
          </Group>
        </Table.Td>
        <Table.Td ta="right">{totalBars(day).toLocaleString('en-US')}</Table.Td>
        <Table.Td ta="right">
          {day.reports.toLocaleString('en-US')}
          {day.signals > day.reports && (
            <Text span size="xs" c="dimmed">
              {' '}
              (+{day.signals - day.reports} status)
            </Text>
          )}
        </Table.Td>
        <Table.Td>{firedRules(day).join(', ') || '—'}</Table.Td>
        <Table.Td ff="monospace">
          {day.firstSignal ? formatNyTime(Date.parse(day.firstSignal) / 1000) : '—'}
        </Table.Td>
        <Table.Td ta="right">{day.durationMs ? `${(day.durationMs / 1000).toFixed(1)} s` : '—'}</Table.Td>
      </Table.Tr>
      {expanded && (
        <Table.Tr>
          <Table.Td colSpan={COLUMNS} style={{ background: COLORS.background }}>
            <DayAlerts runId={runId} day={day} />
          </Table.Td>
        </Table.Tr>
      )}
    </Fragment>
  );
}
