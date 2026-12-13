import { Alert, Button, Chip, Group, Loader, Modal, MultiSelect, NumberInput, Select, Stack, Tabs, TagsInput, Text } from '@mantine/core';
import { useEffect, useState } from 'react';
import { fetchCatalog } from '../api/backtest';
import type { BacktestCatalog, BacktestConfig } from '../api/types';

const DEFAULT_SYMBOLS = ['ES', 'NQ', 'YM', 'RTY'];
const DEFAULT_WINDOW = '3-4';
const WEEKDAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY'];

interface Props {
  opened: boolean;
  onClose(): void;
  /** Resolves when the run started; rejects with the reason it did not (shown in the dialog). */
  onApply(config: BacktestConfig): Promise<void>;
}

/** Picks what a backtest runs: the dates, the instruments and the rules. */
export function BacktestConfigModal({ opened, onClose, onApply }: Props) {
  const [catalog, setCatalog] = useState<BacktestCatalog | null>(null);
  const [loadError, setLoadError] = useState<string | null>(null);
  const [symbols, setSymbols] = useState(DEFAULT_SYMBOLS);
  const [rules, setRules] = useState<string[]>([]);
  const [windows, setWindows] = useState<Record<string, string[]>>({});
  const [closing, setClosing] = useState<string | null>(null);
  const [brokenPoints, setBrokenPoints] = useState<number | string>('');
  const [reachedPoints, setReachedPoints] = useState<number | string>('');
  const [applying, setApplying] = useState(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (!opened) {
      return;
    }
    const controller = new AbortController();
    setLoadError(null);
    fetchCatalog(controller.signal)
      .then((loaded) => {
        setCatalog(loaded);
        setRules((chosen) => (chosen.length > 0 ? chosen : loaded.rules.map((r) => r.type).slice(0, 1)));
      })
      .catch((failure: unknown) => {
        if (!controller.signal.aborted) {
          setLoadError(failure instanceof Error ? failure.message : String(failure));
        }
      });
    return () => controller.abort();
  }, [opened]);

  const minSymbols = Math.max(1, ...(catalog?.rules.filter((r) => rules.includes(r.type)).map((r) => r.minSymbols) ?? []));
  const problem =
    rules.length === 0
      ? 'Pick at least one rule'
      : symbols.length < minSymbols
        ? `The chosen rules need at least ${minSymbols} instruments`
        : null;

  const apply = async () => {
    setError(null);
    setApplying(true);
    try {
      const params: Record<string, number> = {};
      if (typeof brokenPoints === 'number') {
        params.brokenPoints = brokenPoints;
      }
      if (typeof reachedPoints === 'number') {
        params.reachedPoints = reachedPoints;
      }
      await onApply({ symbols, rules, windows, ...(closing ? { closing: { type: closing, params } } : {}) });
      onClose();
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
    } finally {
      setApplying(false);
    }
  };

  return (
    <Modal opened={opened} onClose={onClose} title="Backtest settings" size="md">
      <Stack gap="sm">
        {loadError && (
          <Alert color="red" variant="light" title="Could not load the rules">
            {loadError}
          </Alert>
        )}
        {catalog && !catalog.available && (
          <Alert color="orange" variant="light" title="No history service configured">
            Set ALERT_BACKTEST_ENDPOINT on the service to the history service, then restart it.
          </Alert>
        )}
        {!catalog && !loadError && <Loader size="xs" />}
        <Text size="xs" c="dimmed">
          There is no date range: the history provider decides which days exist, and the run processes what it sends.
          Which days the simulator has is set on its own page.
        </Text>
        <Tabs defaultValue="run">
          <Tabs.List>
            <Tabs.Tab value="run">Run</Tabs.Tab>
            <Tabs.Tab value="windows">Windows</Tabs.Tab>
            <Tabs.Tab value="closing">Closing</Tabs.Tab>
          </Tabs.List>
          <Tabs.Panel value="run" pt="sm">
            <Stack gap="sm">
                <TagsInput
                  label="Instruments"
                  description="Every chosen rule runs on all of them. Uppercase symbols, e.g. ES"
                  value={symbols}
                  onChange={(list) => setSymbols([...new Set(list.map((s) => s.trim().toUpperCase()).filter(Boolean))])}
                />
                        <MultiSelect
                  label="Rules"
                  data={catalog?.rules.map((r) => ({ value: r.type, label: r.type })) ?? []}
                  value={rules}
                  onChange={setRules}
                  placeholder="Pick rules"
                />
            </Stack>
          </Tabs.Panel>
          <Tabs.Panel value="windows" pt="sm">
            <Stack gap="xs">
              <Text size="xs" c="dimmed">
                Per trading day of the week, pick one or several: the first quarter of 3-3 captures the range, the second is
                checked against it. 3-4 is 3-3-3 then 3-3-4; 2-3 is 3-3-2 then 3-3-3; 1-2 is 3-3-1 then 3-3-2. No pick skips
                the day.
              </Text>
              {WEEKDAYS.map((day) => (
                <Group key={day} justify="space-between">
                  <Text size="sm" w={100}>
                    {day.charAt(0) + day.slice(1).toLowerCase()}
                  </Text>
                  <Chip.Group
                    multiple
                    value={windows[day] ?? [DEFAULT_WINDOW]}
                    onChange={(labels) => setWindows((current) => ({ ...current, [day]: labels }))}
                  >
                    <Group gap={6}>
                      {(catalog?.windows ?? [DEFAULT_WINDOW]).map((label) => (
                        <Chip key={label} value={label} size="xs">
                          {label}
                        </Chip>
                      ))}
                    </Group>
                  </Chip.Group>
                </Group>
              ))}
            </Stack>
          </Tabs.Panel>
          <Tabs.Panel value="closing" pt="sm">
            <Stack gap="sm">
              <Text size="xs" c="dimmed">
                Each alert is followed after it fires. It ends when a bar passes a level, or when its window ends, and the
                run reports the price behind it.
              </Text>
              <Select
                label="Strategy"
                data={catalog?.closing.map((c) => ({ value: c.type, label: c.type })) ?? []}
                value={closing}
                onChange={setClosing}
                placeholder="None: alerts are not followed"
                description={catalog?.closing.find((c) => c.type === closing)?.description}
                clearable
              />
              {closing && (
                <Group grow>
                  <NumberInput
                    label="Broken level, points"
                    description="From the reference price; empty uses the range edge"
                    min={0}
                    value={brokenPoints}
                    onChange={setBrokenPoints}
                  />
                  <NumberInput
                    label="Reached level, points"
                    description="From the reference price; empty uses the opposite range edge"
                    min={0}
                    value={reachedPoints}
                    onChange={setReachedPoints}
                  />
                </Group>
              )}
            </Stack>
          </Tabs.Panel>
        </Tabs>
        {error && (
          <Alert color="red" variant="light" title="The backtest did not start">
            {error}
          </Alert>
        )}
        <Group justify="space-between">
          <Text size="xs" c="dimmed">
            {problem}
          </Text>
          <Group gap="xs">
            <Button variant="default" onClick={onClose}>
              Close
            </Button>
            <Button onClick={apply} loading={applying} disabled={problem !== null || catalog?.available === false}>
              Apply
            </Button>
          </Group>
        </Group>
      </Stack>
    </Modal>
  );
}
