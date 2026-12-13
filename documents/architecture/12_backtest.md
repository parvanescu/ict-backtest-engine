# Backtest

Part of [[00_architecture_overview]]. Reuses the rules of [[04_rule_model]] and [[05_rule_lifecycle]]; the history wire format is in [[06_market_data_contract]]; endpoints and properties in [[09_build_and_run]]. Writing a real history provider: [[07_history_provider_guide]].

A backtest runs the **same rule code as live** over historical trading days and records, per day, what the rules reported. The only things that differ from live are where bars come from and how rules are scheduled.

**The service chooses rules, never data.** A run is configured with the rules (later also their fields) and the instruments they need. It has no date range. The history provider decides which days exist, with which timestamps, and when they end; the service processes what it receives, as it does with live bars. To change the time span you configure the provider (for the simulator: its page).

```mermaid
flowchart LR
    H[History provider] -- "REQ/REP: start, page tokens" --> A[ZmqReqRepBacktestAdapter]
    A -- "pages per instrument" --> D[DayAligner]
    D -- "DayBatch: one list per instrument" --> F[DayFeeder]
    F -- "bars in time order" --> P[BacktestDataProvider per symbol]
    P --> B[Basic rules] --> R[Aggregate rule inline]
    R -- RuleResult --> S[BacktestRunService]
    S --> ST[(BacktestResultStore)]
    S -- "/topic/backtests/{runId}" --> UI
```

## Run lifecycle

1. `POST /api/backtests` with `{symbols, rules}`. The request is validated (rule types known, enough distinct valid symbols) and the run is created **with no days**. The response is `202` with the run.
2. A run owns a **private context** (its own `ProviderManager` and `RuleRegistry` built from the same factories), so it never touches live rules or live signals, and runs can go in parallel.
3. The run asks the provider for the first page of each instrument and then, day after day: `DayAligner` releases the next trading day, the bars are fed to the rules, a row is recorded. The next day is fetched while the current one is processed, never further ahead.
4. **Days appear as the provider sends them**, dated from their bars; there is no list of days to fill in and no progress percentage (the total is unknown). Day status: `RUNNING`, `DONE`, `FAILED` (the rules or the bar order failed that day; the run goes on), `CANCELLED` (cut by cancel).
5. Run status: `RUNNING`, `DONE` (the provider has no more pages), `CANCELLED` (`DELETE /api/backtests/{runId}`), `FAILED`.

A page that cannot be fetched (no reply after the retries, an error reply, invalid bars) **fails the run** and keeps the days already done: the instrument's chain has no next token without that page, and the service never guesses dates.

Rules reset their state by themselves when the first bar of a new trading day arrives, so no day reset step exists.

## Aligning instruments

Each instrument has its own chain of pages (a page gives the token of the next), fetched in parallel. `DayAligner` turns the chains into trading days:

- bars are dated by their own timestamps with `TimeGrid` (18:00 New York to 18:00); page boundaries mean nothing, a page may hold several days or end in the middle of one;
- **a day is released only when every instrument that has bars on it has delivered them**, which needs each chain read one page ahead (to know the day is complete): about two days per instrument in memory;
- an instrument with no bars on a day, or whose chain ended earlier, contributes an empty list. It is not waited for and not an error. The day row lists it as "No bars: ES", because a rule that needs it cannot judge that day. Emitting nothing in that case is the rule's own behaviour (the sweep rule never judges a day with a missing instrument).

## Providers, ordering and sync between instruments

`BacktestDataProvider` replaces `ZmqDataProvider` behind the same `DataProvider` interface and `ProviderManager`, so rules subscribe to `OHLCV.<symbol>` exactly as live, and each bar reaches only the rules of its symbol.

`DayFeeder` merges the lists of a day into **one global time order** (`startTime`, ties by symbol). The framework has no cross-instrument sync layer: multi-instrument rules correlate bars by event time themselves (for the sweep rule: pending checks decided by a bar at, or after, the trigger second of the other instrument; see [[06_sequence_range_sweep_design]]). Live arrival order across instruments is not deterministic and the rules tolerate that. The backtest's merged order has no skew at all, so a run is repeatable, and it avoids live's rare cases (an instrument more than 64 s ahead of another can have a check dropped silently; "one event per target" can keep a later second). A backtest can therefore differ from live on a day where live skew caused one of those.

## Rates and threading

A full day is up to 86,400 bars per instrument, 345,600 for four, published from the run's single thread as fast as the rules consume them. Nothing is sent per bar: only a `DayResult` per day leaves the process.

Live aggregate rules own a queue and a thread (providers call them from several threads). `AggregateRule.enqueue` is unbounded, so an unthrottled feeder would flood it. In a backtest, `RuleRegistry` is built with `inline = true` and each aggregate processes an event **on the calling thread, before the call returns**. That is the backpressure: there is no queue, the order is deterministic.

## Results

`BacktestResultStore` keeps, per run, the `DayResult` rows and the signals of each day (the same `Signal` records live uses, numbered per run). In memory only for now, at most `alert.backtest.max-runs` runs; the interface is the place to add a database. Results are lost on restart.

## Sweep window per weekday

The sweep captures a range in one quarter of 3-3 and watches the next. Default `3-4`: 3-3-3 captured, 3-3-4 watched. `2-3` is 3-3-2 then 3-3-3, `1-2` is 3-3-1 then 3-3-2. The run request's `windows` maps a weekday of the trading day (`MONDAY`...) to a list of them: one or several per day. A missing day uses `3-4`, an empty list skips the day, and the catalog lists the choices. `WatchSchedule` (framework-free) groups the weekdays by window; the run builds **one lane per window**, each a private context (own rules, own open-alert book) fed the same bars, and keeps only the results of the weekdays that picked that window. Factories that implement `WatchScheduled` are rebuilt with the lane's schedule, so live rules keep `3-4`. Every signal of a run carries its `window` in the evidence. The late-start check follows the day's capture quarter (the first bar must start before it), and a followed alert ends at the end of the quarter after the watched one.

In the day detail, a closing report is matched to its entry by window, instrument and the closing's `referenceTime` (the entry's time). The detail shows one row per entry with how it ended, and tints the entry and closing rows of a pair with the same number (`#1 entry`, `#1 closing`).

## Closing alerts

A run can follow its alerts after they fire. The request's optional `closing` is `{type, params}`; the catalog lists the types.

- A rule result may carry a `TrackedSetup` (instrument, side, reference price, named levels `L` and `H`, end time). The sweep rule attaches one to each `RANGE_SWEEP_EVENT`: the target's bar price in the check second, its range `L` and `H`, and the end of 3-4-1 (10:52:30 New York) as end time.
- `OpenAlertBook` (framework-free, one per run) keeps the open setups and checks every later bar of their instrument, in bar-time order, with the chosen `ClosingStrategy` (built by a `ClosingStrategyFactory` from the params). Bars just before the setup arrived are replayed. A strategy is one class plus one factory.
- `RANGE_LEVELS`: for a `LOW` side, `LEVEL_BROKEN` when a bar's low is below `L` and `LEVEL_REACHED` when its high is above `H`; `HIGH` mirrors. A bar past both counts as broken. `WINDOW_ENDED` on the first bar at or after the end time, with the last close; `DATA_ENDED` if the day's bars run out first. `brokenPoints` and `reachedPoints` replace an edge with points from the reference price.
- Each outcome is a `REPORT` signal of the day (scope: the instrument) with the side, reference price, level and price; no order or position wording.

## API

| Call | Use |
|------|-----|
| `GET /api/backtests/catalog` | `{available, rules:[{type, minSymbols}], closing:[{type, description}], windows:["1-2","2-3","3-4"]}` for the settings dialog |
| `POST /api/backtests` | Start a run with `{symbols, rules, closing?, windows?}` (`windows`: weekday to a list of windows) |
| `GET /api/backtests`, `GET /api/backtests/{runId}` | List runs; one run with its day rows so far (use it to catch up after subscribing) |
| `DELETE /api/backtests/{runId}` | Cancel |
| `GET /api/backtests/{runId}/days/{day}/signals` | The alerts of a day, for the detail row |
| `/topic/backtests/{runId}` | `BacktestEvent {runId, status?, error?, day?}`: a day row that appeared or changed, or the new run status |

A client subscribes to the topic, then fetches the run, then merges events by day.

## Trying it locally

`./gradlew demoAdapter --args="--history-endpoint tcp://127.0.0.1:5558"` starts the simulator with a history provider. Its page (`http://127.0.0.1:5557`) has a **History data for backtests** panel: first day, last day and scenario (one of the four, or all four taking turns by date). It serves every weekday of that span, 90 minutes of bars per day (the simulator's window); the defaults are 2026-10-12 to 2027-04-12. Apply changes the data the next run sees. Start the service with `ALERT_BACKTEST_ENDPOINT=tcp://127.0.0.1:5558` (compose does this), open the UI, switch to `Backtest`, choose the rules and press `Apply`.

For a provider with real data, or a different language, see [[07_history_provider_guide]], which comes with a complete Python example (`documents/implementation_strategy/examples/history_provider_example.py`).
