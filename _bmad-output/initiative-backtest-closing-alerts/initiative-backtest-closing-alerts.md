---
id: 2
type: initiative
title: "Close backtest alerts against range levels"
parent: none
sources: []
companions: []
after: []
refined: false
risk: medium
---

# Close backtest alerts against range levels

## Description

A backtest alert (for the Sequence range sweep, a target instrument that qualified) is today a one-off message. This initiative keeps each alert open in memory during the run and checks later bars of its instrument against levels, so the run reports how the alert resolved: a level broken, a level reached, or the window ended with neither.

## Outcome

A developer starts a backtest, picks a closing strategy in the settings dialog, and each day's alerts show how every open alert resolved, with the prices behind it.

## Requirements

R1: A rule can publish a trackable setup: instrument, side, reference price, named levels, end time. The Sequence range sweep does so for each `RANGE_SWEEP_EVENT`, with its target's range `H` and `L`, the target bar's price as reference, and the end of 3-4-1 (10:52:30 New York) as end time. Shown by a run where each event has a resolution.
R2: Open setups are kept per run in memory and checked against every later bar of their instrument in bar-time order. Shown by a run where an alert resolves on the first bar past a level.
R3: A closing strategy decides the outcome and is chosen by config; a new strategy is one class and one factory, with no change to the book or the run. Shown by a test strategy added without touching either.
R4: The range-level strategy resolves an alert as `LEVEL_BROKEN` (price past the range edge the alert's side was drawn from: `L` for a `LOW` side, `H` for a `HIGH` side), `LEVEL_REACHED` (price past the opposite edge), or `WINDOW_ENDED` (the end time passes with neither, reporting the last price). The setup is then closed.
R5: The backtest settings dialog has a closing step to pick the strategy and its parameters; the choice travels with the run request. Shown by a run started from the dialog.
R6: A level can be given as points from the reference price instead of the range edge. Shown by a run where a 5-point level resolves an alert.
R7: A backtest picks, for each weekday, which quarters of 3-3 the sweep uses: 3-4 (3-3-3 captured, 3-3-4 watched, the default), 2-3 or 1-2. Shown by a run where a day set to 2-3 judges 3-3-3 bars against the 3-3-2 range.

## Constraints

- Outcome texts are computed facts ("Price 5120.00, below Low 5121.00"); no stop, take profit, position or order wording anywhere, in code, API or UI (AGENTS.md Policy).
- Backtest only; no order routing, account access or execution (AGENTS.md Policy).
- Resolution uses bar timestamps (UTC), never the wall clock; the end time comes from the grid (AGENTS.md Conventions).
- Core classes (book, strategies, setups) carry no Spring annotations; only `*Factory` classes are components.
- `documents/` is updated in the same PR as the behavior, including the open question in `sequence_range_sweep.md` on a price reference.

## Done when

- Stories 1 to 3 are done and their checks pass.
- With `docker compose up --build`, a backtest with the range-level strategy shows a resolution for every alert of the day.

## Boundaries

- Out: live (non-backtest) closing alerts; multiple strategies at once; any change to when the sweep rule fires.

## References

- documents/architecture/12_backtest.md; documents/implementation_strategy/rules/sequence_range_sweep.md

## Notes

- Decision: 2026-12-13 — "stop loss" and "take profit" are named invalidation and objective levels (no trading wording).
- Decision: 2026-12-13 — for a `LOW` side the broken-level is `L`, the reached-level is `H`; `HIGH` mirrors (user confirmed).
- Decision: 2026-12-13 — end time is the end of 3-4-1, 10:52:30 New York (user confirmed).
- Assumption: a level "from the user" is points from the reference price, not an absolute price.
