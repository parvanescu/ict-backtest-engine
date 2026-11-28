import { Alert, Button, Group, Loader, Modal, MultiSelect, Stack, TagsInput, Text } from '@mantine/core';
import { useEffect, useState } from 'react';
import { fetchCatalog } from '../api/backtest';
import type { BacktestCatalog, BacktestConfig } from '../api/types';

const DEFAULT_SYMBOLS = ['ES', 'NQ', 'YM', 'RTY'];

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
      await onApply({ symbols, rules });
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
