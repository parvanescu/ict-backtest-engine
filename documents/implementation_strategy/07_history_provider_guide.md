# Writing a History Provider

Part of [[00_overview]]. The wire contract this guide implements is in [[06_market_data_contract]] (section "History pull for backtests"); how the service uses it is in `documents/architecture/12_backtest.md`. This note is for **whoever builds the provider for real data**, a developer or Claude working from this file. It is meant to be enough on its own together with the contract.

## What you are building

A small standalone process that:

1. binds a **ZeroMQ REP socket** and answers JSON requests, one reply per request;
2. knows where your historical 1-second bars live (files, a database, a vendor API);
3. hands them out **one trading day of one instrument per page**, each page pointing to the next with a token.

That is all. The service (the backtest engine in `alert-service`) does the rest: it aligns the instruments, builds the day rows, runs the rules. **You decide what exists**: which days, which instruments, which timestamps, where the data ends. The service never asks for a date and has no date setting; configure the range in *your* provider (the simulator has a page for it).

It is the backtest twin of the live MD adapter, which pushes bars on a PUB socket; here the service pulls. Like the adapter it is **outside this project**: the service contains no data provider, and none must be added to it.

## Two requests

Only two requests exist. Full field tables are in [[06_market_data_contract]].

```
service ── {"op":"start","symbols":["ES","NQ","YM","RTY"]} ──────────────▶ provider
service ◀─ {"pages":{"ES":"ES@2026-10-12","NQ":"NQ@2026-10-12", ...}} ──── provider

service ── {"op":"page","symbol":"ES","page":"ES@2026-10-12","chunk":0} ─▶ provider
service ◀─ {"chunk":0,"chunks":1,"next":"ES@2026-10-13","bars":[...]} ───── provider
service ── {"op":"page","symbol":"ES","page":"ES@2026-10-13","chunk":0} ─▶ ...
           ... until a reply has "next": null
```

- `start` returns the **first page token of every requested symbol you have data for** (leave the others out).
- `page` returns the bars of one page and the token of the next page (`null` at the end).
- A **token** is any non-empty string you invent. The service never parses it, only sends it back.
- Several instruments are fetched **in parallel on separate sockets**, so the service sends requests for different symbols at the same moment.

## Rules the data must follow

| Rule | Why |
|------|-----|
| **1-second bars**, completed, in the `BarEvent` format: `startTime` = UTC epoch **nanoseconds** (a number, not seconds or milliseconds), `open` `high` `low` `close` decimals, `volume` integer | Same bar as live ([[06_market_data_contract]]) |
| `high >= low` | An invalid bar fails the run |
| **Time order within a symbol, across all its pages** | A bar on an earlier *day* than a bar already received fails the run; a bar out of order inside a day fails that day. Within a page and from page to page, times only go forward |
| **One continuous series per symbol**, contract roll already applied | Same as the live adapter ([[01_instruments_and_data]]) |
| A second without trades has **no bar**; do not invent bars | Gaps are normal, the rules handle them |
| Bars are dated by the service with the trading-day grid: a trading day runs **from 18:00 New York the evening before to 18:00 New York**. Bars from 18:00 to midnight belong to the *next* date | Aim your pages at that boundary (below) |
| The same token returns the same page and chunk every time | The service repeats a request after a timeout; a lost reply must be safe to ask again |

### Pages and trading days

The easiest and recommended page is **exactly one trading day** of one symbol: from 18:00 New York the previous evening to 18:00 on the day. But you do not have to get it right: the service re-groups bars by their own timestamps, joins a day that continues over several pages, and splits a page that spans several days. What it cannot fix is order: do not send a day twice, and do not go back in time. If one instrument has no bars on a day, just skip that day in its chain (its next page jumps to the next day it has): the service gives it an empty list for the skipped one and shows "No bars: ES" on the day's row.

Pages of different instruments need not line up; each symbol has its own chain and size. They are aligned by the bars' timestamps.

### Large pages: chunks

A 24 h day is up to 86,400 bars (about 13 MB of JSON). If you do not want to send that in one reply, split a page into `chunks` replies of `chunk` 0 .. `chunks - 1`, each carrying part of the bars in order and the same `next`. Repeat the same `chunks` in every reply. A small provider can leave `chunks` out and always send everything in one reply. Choosing the chunk size is up to you (the simulator uses 3,600 bars, about 0.5 MB).

## Token design

Prefer **stateless** tokens that carry all you need to produce the page, so a restart or a repeated request changes nothing:

| Data lives in | Token could be |
|---------------|----------------|
| Daily files | `ES/2026-10-12.parquet` or the plain path |
| A SQL table | `ES@2026-10-12`, or `ES@<last timestamp>` when pages are not whole days |
| A vendor API | `ES@2026-10-12`, or the vendor's own continuation cursor |
| Object storage | the object key |

Avoid keeping a position per client in the provider: a repeated request would then skip a page.

## Failure behaviour

- **Always answer.** A REP socket that receives a request must reply before it can receive the next. Wrap the handling in `try/except` and reply `{"error":"what went wrong"}` on any exception (the example does).
- The service waits `alert.backtest.request-timeout` (30 s) for a reply, then repeats the request on a new socket twice, then **fails the run** and keeps the days already done. So if getting a page can take longer than 30 s (a cold vendor call), either make it faster, or raise that setting.
- Return `{"error": ...}` for real problems (quota exceeded, corrupt file). Return an **empty `bars` list** or `"next": null` only for "there is no more data": they are not failures.
- A symbol you do not know: leave it out of `start`'s `pages`.

## The example

`documents/implementation_strategy/examples/history_provider_example.py` is a complete provider in about 100 lines of Python with `pyzmq`. It serves synthetic bars, so it runs with no data. The part to replace is the `Source` class (`has_data`, `next_day`, `bars`); the protocol code below it stays as it is.

```
pip install pyzmq
python documents/implementation_strategy/examples/history_provider_example.py --endpoint tcp://127.0.0.1:5560 --from 2026-10-12 --to 2026-10-23
```

The Java reference is `HistoryServer` (test sources, `project/system/src/test/java/com/alert_service/demo/`): same protocol, with scenario data and a configuration page (see the simulator, [[11_ui]]). It is what `./gradlew demoAdapter --args="--history-endpoint ..."` runs.

## Trying your provider

1. **Probe it by hand** (any language with ZeroMQ; this one is Python):

   ```python
   import json, zmq
   s = zmq.Context().socket(zmq.REQ); s.connect("tcp://127.0.0.1:5560")
   def ask(request):
       s.send_json(request); return s.recv_json()
   first = ask({"op": "start", "symbols": ["ES", "NQ"]})
   print(first)
   page = ask({"op": "page", "symbol": "ES", "page": first["pages"]["ES"], "chunk": 0})
   print(page["chunk"], page["chunks"], page["next"], len(page["bars"]), page["bars"][:1])
   ```

   Follow `next` to the end and check: times only increase, the last page has `next: null`, asking the same token twice gives the same bars.

2. **Run the service against it.** In `project/system`, with the live market data adapter's endpoint as you usually have it:

   ```
   ALERT_BACKTEST_ENDPOINT=tcp://127.0.0.1:5560 ./gradlew bootRun       (PowerShell: $env:ALERT_BACKTEST_ENDPOINT="tcp://127.0.0.1:5560")
   ```

   Open the UI, switch to `Backtest`, pick the rules and press `Apply`. Check the grid: one row per trading day you have data for, the `Bars` column equal to what you expect (a day with the wrong date, or two rows for what should be one day, means the page times and the 18:00 New York boundary disagree), no unexpected "No bars" badges.

3. **Failures are visible.** A wrong bar, a bar going back in time, an error reply, or a silent provider ends the run with the reason in an alert at the top of the screen, naming the instrument and token.

## Common mistakes

| Mistake | Symptom |
|---------|---------|
| `startTime` in seconds or milliseconds | Bars land in 1970; rows with dates in 1970 |
| Local time instead of UTC | Days shifted by hours; the 18:00 boundary falls in the wrong place |
| Not replying to a request after an exception | Every later request times out, the run fails after about 90 s |
| A day's bars split over two pages that are not in order | `bars go back` error (run fails) or `bars out of order` (the day fails) |
| Making up empty bars for gaps | Rules see flat prices that did not exist |
| Several days in one huge reply | Slow and memory heavy; split into chunks or per-day pages |
| Giving a position per client instead of per token | A repeated request skips a page after a timeout |

## Prompt for Claude

To have Claude build a provider for your data, give it this note, [[06_market_data_contract]] and the example, and say something like:

> Implement a history provider for alert-service following `documents/implementation_strategy/07_history_provider_guide.md` and the history section of `06_market_data_contract.md`. My data is <where it lives and its format: tables, files, columns, time zone, how contracts are rolled>. Language: <Python/Java/Node>. Use a stateless token of the form <...>. Pages are one trading day (18:00 New York to 18:00) per symbol. Start from `examples/history_provider_example.py` and replace only the data source. Add a probe script that follows every chain and checks the rules in the guide (increasing times, ends with `next: null`, same token gives the same page), and say how to run it.
