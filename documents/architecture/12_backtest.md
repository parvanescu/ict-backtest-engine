# Backtest

Part of [[00_architecture_overview]]. Reuses the rules of [[04_rule_model]] and [[05_rule_lifecycle]]; the history wire format is in [[06_market_data_contract]]; endpoints and properties in [[09_build_and_run]].

A backtest runs the **same rule code as live** over historical trading days and records, per day, what the rules reported. The only things that differ from live are where bars come from and how rules are scheduled.

```mermaid
flowchart LR
    H[History service] -- "REQ/REP chunks" --> A[ZmqReqRepBacktestAdapter]
    A -- "DayBatch: one list per symbol" --> F[DayFeeder]
    F -- "bars in time order" --> P[BacktestDataProvider per symbol]
    P --> B[Basic rules] --> R[Aggregate rule inline]
    R -- RuleResult --> S[BacktestRunService]
    S --> ST[(BacktestResultStore)]
    S -- "/topic/backtests/{runId}" --> UI
```

## Run lifecycle

1. `POST /api/backtests` with `{from, to, symbols, rules}`. The request is validated (range at most `alert.backtest.max-days`, rule types known, enough symbols) and the run is created with one `PENDING` row per calendar date. The response is `202` with the run.
2. A run owns a **private context** (its own `ProviderManager` and `RuleRegistry` built from the same factories), so it never touches live rules or live signals, and runs can go in parallel.
3. For each day: fetch (the next day is fetched while the current one is processed, never further ahead), publish, record. Status per day: `PENDING`, `RUNNING`, `DONE`, `NO_DATA` (empty day, e.g. a weekend), `FAILED` (fetch error, invalid bars, rule error; the run continues), `SKIPPED` (cancelled).
4. Run status: `RUNNING`, `DONE`, `CANCELLED` (`DELETE /api/backtests/{runId}`), `FAILED` (unexpected error).

Rules reset their state by themselves when the first bar of a new trading day arrives, so no day reset step exists. A day labelled `D` is the grid's trading day: 18:00 New York on the evening before up to 18:00 on `D`.

## Providers and ordering

The history adapter hands over **a whole day, one list per symbol**. `BacktestDataProvider` replaces `ZmqDataProvider` behind the same `DataProvider` interface and `ProviderManager`, so rules subscribe to `OHLCV.<symbol>` exactly as live, and each bar reaches only the rules of its symbol.

`DayFeeder` merges the lists into **one global time order** (`startTime`, ties by symbol). Live arrival order across symbols is not deterministic; the backtest's is, so a run is repeatable. A list out of order, or holding another symbol's bar, fails the day.

## Rates and threading

A full day is up to 86,400 bars per symbol, 345,600 for four symbols, published from the run's single thread as fast as the rules consume them. Nothing is sent per bar: only a `DayResult` per day leaves the process.

Live aggregate rules own a queue and a thread (providers call them from several threads). `AggregateRule.enqueue` is unbounded, so an unthrottled feeder would flood it. In a backtest, `RuleRegistry` is built with `inline = true` and each aggregate processes an event **on the calling thread, before the call returns**. That is the backpressure: there is no queue, the order is deterministic, and memory stays at about two days of bars.

## Transfer

One request per symbol and chunk (3,600 bars by default, about 0.5 MB of JSON), symbols in parallel, each on its own socket. A request without a reply is retried on a new socket (`alert.backtest.retries`), then the day fails. Format: [[06_market_data_contract]].

## Results

`BacktestResultStore` keeps, per run, the `DayResult` rows and the signals of each day (the same `Signal` records live uses, numbered per run). In memory only for now, at most `alert.backtest.max-runs` runs; the interface is the place to add a database. Results are lost on restart.

## API

| Call | Use |
|------|-----|
| `GET /api/backtests/catalog` | `{available, rules:[{type, minSymbols}]}` for the configuration dialog |
| `POST /api/backtests` | Start a run |
| `GET /api/backtests`, `GET /api/backtests/{runId}` | List runs; one run with its day rows (use it to catch up after subscribing) |
| `DELETE /api/backtests/{runId}` | Cancel |
| `GET /api/backtests/{runId}/days/{day}/signals` | The alerts of a day, for the detail row |
| `/topic/backtests/{runId}` | `BacktestEvent {runId, status?, error?, day?}`: a changed day row, or the new run status |

A client subscribes to the topic, then fetches the run, then merges events by day.

## Trying it locally

`./gradlew demoAdapter --args="--history-endpoint tcp://127.0.0.1:5558"` starts the demo history service next to the simulator: every weekday from 2026-10-12 to 2027-04-12, 90 minutes of bars per day (the simulator's window), with the four scenarios taking turns by date. Start the service with `ALERT_BACKTEST_ENDPOINT=tcp://127.0.0.1:5558` (compose does this for you), open the UI, switch to `Backtest`, pick 2026-10-12 as the first day and use the `1 day` to `6 months` buttons for the last day. A 6-month run (130 trading days, 52 weekend days without data) takes about a minute, nearly all of it the demo service generating bars.
