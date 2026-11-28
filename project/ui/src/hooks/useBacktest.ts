import { useCallback, useEffect, useState } from 'react';
import { cancelBacktest, fetchBacktest, startBacktest } from '../api/backtest';
import { BACKTESTS_TOPIC } from '../api/config';
import { useConnection, useStomp } from '../api/StompProvider';
import type { BacktestConfig, BacktestEvent, BacktestRun } from '../api/types';
import { applyEvent, isRunning, mergeRun } from '../lib/backtest';

/** While a run is going, the run is fetched this often as a safety net for progress messages that were missed. */
const CATCH_UP_MS = 2000;

/**
 * One backtest run on screen. {@link start} creates the run, then the hook subscribes to its progress topic and
 * fetches the run to catch up on what happened before the subscription; both are merged day by day, so neither
 * can undo the other.
 */
export function useBacktest() {
  const connection = useStomp();
  const { status, epoch } = useConnection();
  const [run, setRun] = useState<BacktestRun | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [starting, setStarting] = useState(false);
  const runId = run?.runId ?? null;
  const running = isRunning(run);

  const start = useCallback(async (config: BacktestConfig) => {
    setError(null);
    setStarting(true);
    try {
      setRun(await startBacktest(config));
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
      throw failure;
    } finally {
      setStarting(false);
    }
  }, []);

  const cancel = useCallback(async () => {
    if (!runId) {
      return;
    }
    try {
      await cancelBacktest(runId);
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : String(failure));
    }
  }, [runId]);

  useEffect(() => {
    if (!runId || status !== 'connected') {
      return;
    }
    const controller = new AbortController();
    const catchUp = async () => {
      try {
        const fetched = await fetchBacktest(runId, controller.signal);
        setRun((current) => (current?.runId === runId ? mergeRun(current, fetched) : current));
      } catch (failure) {
        if (!controller.signal.aborted) {
          setError(failure instanceof Error ? failure.message : String(failure));
        }
      }
    };
    const unsubscribe = connection.subscribe(BACKTESTS_TOPIC + runId, (body) => {
      setRun((current) => (current ? applyEvent(current, body as BacktestEvent) : current));
    });
    void catchUp();
    const timer = running ? setInterval(() => void catchUp(), CATCH_UP_MS) : undefined;
    return () => {
      controller.abort();
      unsubscribe();
      if (timer) {
        clearInterval(timer);
      }
    };
  }, [connection, runId, status, epoch, running]);

  return { run, error, starting, running, start, cancel };
}
