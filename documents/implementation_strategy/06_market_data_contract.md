# Market Data Contract

Part of [[00_overview]]. Replaces the earlier assumption in [[01_instruments_and_data]] that the service chooses and fetches its own data. How the service consumes it: [[02_market_data_ingestion]].

## Principle

The service **never requests data**. It only **listens to ZeroMQ** and reacts to bar events. Getting data from a provider and converting it into the format below is the job of a separate **market data (MD) adapter**, written by whoever deploys the service.

```mermaid
flowchart LR
    P1[Provider A<br/>e.g. Databento] --> AD1[MD adapter A]
    P2[Provider B<br/>e.g. broker API] --> AD2[MD adapter B]
    AD1 -- "ZeroMQ PUB<br/>[topic, BarEvent]" --> SUB
    AD2 -- "ZeroMQ PUB<br/>[topic, BarEvent]" --> SUB
    subgraph SVC [alert-service]
        SUB[ZeroMQ SUB<br/>one per topic] --> V[Validate and decode]
        V --> R[Rules]
    end
```

The adapter is also responsible for **contract roll**, publishing one continuous series per symbol (details in [[01_instruments_and_data]]).

Everything left of the ZeroMQ line is out of scope for this project. We only document the contract.

## What providers offer (research)

Providers expose pre-aggregated bars at a small set of fixed sizes. For example Databento's OHLCV schemas are `ohlcv-1s`, `ohlcv-1m`, `ohlcv-1h` and `ohlcv-1d`, built from trades. Their `ts_event` is the **inclusive start** of the bar, and **no record is emitted for an interval with no trades**. Polygon/Massive offers 1-second bars too.

Consequences for the contract:
- Bar timestamps mean **bar start**, so we adopt that convention.
- **Gaps are normal**; a missing second is not an error.

Sources: [Databento OHLCV schema](https://databento.com/docs/schemas-and-data-formats/ohlcv), [Databento futures](https://databento.com/futures), [Polygon vs Databento comparison](https://www.edgeful.com/blog/posts/futures-data-api-polygon-databento-edgeful-comparison).

## Bar size: always 1 second

Every bar covers exactly **one second**. The adapters guarantee it, so the bar size appears nowhere in the contract: not in the topic, not in the payload. Every level of the grid down to 22.5 min is a whole number of seconds, so all those windows are exact. The 5.625-min level has half-second boundaries; it is handled by the fixed rule "a bar belongs to the window containing its start time" (see [[02_time_model]]), with an error of at most 0.5 s.

## Topics and messages

| Item | Value |
|------|-------|
| Topic | `<DATATYPE>.<SYMBOL>`, e.g. `OHLCV.ES` |
| Message | ZeroMQ multipart: frame 1 = topic, frame 2 = JSON `BarEvent` |
| Sockets | Adapters bind PUB; the service connects one SUB per topic it needs |

## BarEvent

| Field | Type | Meaning |
|-------|------|---------|
| `symbol` | string | Instrument (e.g. ES, NQ, YM, RTY); the adapter maps provider contract names to these |
| `startTime` | int64 | Bar start, **UTC** epoch **nanoseconds** (inclusive) |
| `open` `high` `low` `close` | decimal | Prices |
| `volume` | int64 | Contracts traded in the bar |

Rules:
- The bar covers `[startTime, startTime + 1 s)`.
- `symbol` must match the topic's symbol.
- **A received bar is final.** There are no in-progress updates and no `final` flag; the adapter sends a bar only once it is complete.
- Bars must be sent in time order per symbol. Late or duplicate bars are not handled for now (see open items).
- **Wire format is JSON**, one bar per ZeroMQ message.

Example (topic `OHLCV.NQ`):

```json
{
  "symbol": "NQ",
  "startTime": 1760133600000000000,
  "open": 25012.25,
  "high": 25013.00,
  "low": 25011.75,
  "close": 25012.75,
  "volume": 42
}
```

## History pull for backtests (REQ/REP)

The principle above (the service never requests data) holds for live data. The **backtest** ([[12_backtest]]) is the one exception: it pulls history from a **history provider** that the deployer runs, the same kind of external component as an MD adapter. The service contains no provider; it only knows the provider's endpoint (`alert.backtest.endpoint`, env `ALERT_BACKTEST_ENDPOINT`). Step-by-step guide to writing one, with a working example: [[07_history_provider_guide]].

**The provider decides everything about the data**: which days exist, which timestamps they hold, when they end. The service never states a date or a range. It asks for the first page of each instrument and follows `next` tokens until the provider has no more; the trading days of the run are whatever the bars' timestamps say.

### Transport

| Item | Value |
|------|-------|
| Sockets | The provider binds one REP socket. The service connects REQ, one request in flight per socket, a new socket per request |
| Encoding | One JSON object per request and per reply (UTF-8) |
| Errors | Any reply may be `{"error":"text"}`; see Failure handling |

### Requests and replies

**1. `start`**: what does the provider have for these instruments?

```json
{"op": "start", "symbols": ["ES", "NQ", "YM", "RTY"]}
```
```json
{"pages": {"ES": "ES@2026-10-12", "NQ": "NQ@2026-10-12", "YM": "YM@2026-10-12", "RTY": "RTY@2026-10-12"}}
```
`pages` maps each symbol to the **token of its first page**. A symbol the provider has no data for is left out. A token is an opaque, non-empty string: the service stores and returns it, and never reads it.

**2. `page`**: fetch one page of one instrument.

```json
{"op": "page", "symbol": "ES", "page": "ES@2026-10-12", "chunk": 0}
```
```json
{"chunk": 0, "chunks": 2, "next": "ES@2026-10-13", "bars": [ {BarEvent}, ... ]}
```

| Field | Meaning |
|-------|---------|
| `bars` | The page's bars of that symbol, in time order, in the `BarEvent` format above (`symbol` may be left out of each bar). A page is normally **one trading day** of one symbol, but the provider chooses its size; it may be empty |
| `next` | Token of the next page of this symbol, or `null` when this is the symbol's last page |
| `chunks` | Into how many replies the provider splits this page (omit for 1). A 24 h day is up to 86,400 bars, about 13 MB of JSON, so a large page is sent in pieces |
| `chunk` | Which piece this reply is. The service asks for `chunk` 0, then 1, up to `chunks - 1`, and joins the bars. `next` is read from the last chunk |

### What the service does with the pages

- **Per instrument, one chain.** Instruments are fetched in parallel and independently; one instrument's page says nothing about another's.
- **Days come from the timestamps.** The service dates every bar with the time grid (`TimeGrid`: a trading day runs from 18:00 New York the evening before to 18:00 that day) and groups bars by that day. It does not count pages and does not trust page boundaries: a page may hold several days, or end in the middle of one; consecutive pages of a day are joined.
- **A day is released when it is complete for every instrument.** Day `D` goes to the rules only after every instrument that has bars on `D` delivered them. To know an instrument's last bar of `D` has arrived, the service reads that instrument one page further. So each instrument is held at most about two days in memory.
- **An instrument without bars on a day gets an empty list for it** (it skipped the day, or its chain ended earlier, or the provider has nothing for it). That is accepted as data, with no waiting, and shown on the day's row ("No bars: ES"). Rules that need that instrument cannot judge the day.
- **Time order.** Within an instrument bars must be in time order, also across pages: a bar on an earlier day than one already received fails the run, and a bar out of order inside a day fails that day. All instruments of a day are then merged into one global time order, ties by symbol, so a run is repeatable and instruments never run ahead of each other.

### Failure handling

| Situation | Result |
|-----------|--------|
| No reply within `alert.backtest.request-timeout` (30 s) | The same request is repeated on a new socket, `alert.backtest.retries` (2) more times, then the run **fails** with a message naming the instrument and token |
| `{"error": "..."}` reply, malformed JSON, a bar of another symbol, an invalid bar (`high` below `low`) | The run fails immediately with the provider's text |
| The provider answers `next: null`, empty `bars`, or leaves a symbol out of `pages` | Not a failure: no more data (for that page or instrument) |

A run that fails keeps the days finished before it. It cannot skip a lost page: without it the instrument's chain has no `next` token, and the service does not guess dates. **Asking again must be safe**: the same token must always return the same page and chunk, so a provider keeps no per-client position; whatever it needs is in the token.

## Open items

Decided: JSON wire format, completed bars only, 1-second bars only (no granularity field), multipart `[topic, json]` with one topic per data type and symbol.

Decided: **the adapter handles contract roll**, switching only at the trading-day boundary (18:00 New York). See [[01_instruments_and_data]].

Deferred:
- Late, duplicate, out-of-order and stale bars: **not handled for now**. The service assumes ordered, unique bars per symbol.
- Backtest error measurement: belongs to separate system-level docs.
