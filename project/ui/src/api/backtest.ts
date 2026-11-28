import { HTTP_BASE } from './config';
import type { BacktestCatalog, BacktestConfig, BacktestRun, Signal } from './types';

async function failure(response: Response, what: string): Promise<Error> {
  let detail = '';
  try {
    detail = ((await response.json()) as { error?: string }).error ?? '';
  } catch {
    // no JSON body: the status alone has to do
  }
  return new Error(detail || `${what}: HTTP ${response.status}`);
}

export async function fetchCatalog(signal?: AbortSignal): Promise<BacktestCatalog> {
  const response = await fetch(`${HTTP_BASE}/api/backtests/catalog`, { signal });
  if (!response.ok) {
    throw await failure(response, 'GET /api/backtests/catalog');
  }
  return response.json();
}

/** @returns the new run, every day still pending. Rejects with the service's reason for an invalid request. */
export async function startBacktest(config: BacktestConfig): Promise<BacktestRun> {
  const response = await fetch(`${HTTP_BASE}/api/backtests`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(config),
  });
  if (!response.ok) {
    throw await failure(response, 'POST /api/backtests');
  }
  return response.json();
}

export async function fetchBacktest(runId: string, signal?: AbortSignal): Promise<BacktestRun> {
  const response = await fetch(`${HTTP_BASE}/api/backtests/${encodeURIComponent(runId)}`, { signal });
  if (!response.ok) {
    throw await failure(response, `GET /api/backtests/${runId}`);
  }
  return response.json();
}

export async function cancelBacktest(runId: string): Promise<void> {
  const response = await fetch(`${HTTP_BASE}/api/backtests/${encodeURIComponent(runId)}`, { method: 'DELETE' });
  if (!response.ok && response.status !== 404) {
    throw await failure(response, `DELETE /api/backtests/${runId}`);
  }
}

export async function fetchDaySignals(runId: string, day: string, signal?: AbortSignal): Promise<Signal[]> {
  const response = await fetch(
    `${HTTP_BASE}/api/backtests/${encodeURIComponent(runId)}/days/${encodeURIComponent(day)}/signals`,
    { signal },
  );
  if (!response.ok) {
    throw await failure(response, `GET signals of ${day}`);
  }
  return response.json();
}
