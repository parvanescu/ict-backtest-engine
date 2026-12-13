---
id: 1
type: epic
title: "Closing alerts for backtest runs"
parent: initiative-backtest-closing-alerts
covers: [R1, R2, R3, R4, R5, R6, R7]
sources: []
companions: []
after: []
refined: true
risk: medium
---

# Closing alerts for backtest runs

## Description

Core first (setup, book, strategy interface, range-level strategy, sweep adapter), then config wiring, then the UI step, then point-offset levels. Stories 1 to 3 are one PR; story 4 follows.

## Outcome

A backtest shows how each alert resolved.

## Requirements

R1 (parent R1): A rule publishes a trackable setup; the sweep rule does.
R2 (parent R2): Open setups are kept per run and checked against later bars.
R3 (parent R3): Strategies are pluggable by config through an interface and factory.
R4 (parent R4): The range-level strategy resolves as broken, reached or window ended.
R5 (parent R5): The settings dialog has a closing step.
R6 (parent R6): Levels can be points from the reference price.
R7 (parent R7): The sweep's capture and watch quarters are picked per weekday.

## Done when

- Stories 1 to 3 are done and their checks pass.
- A docker compose backtest shows a resolution for every alert.

## Boundaries

- Out: live closing alerts.

## References

- parent — _bmad-output/initiative-backtest-closing-alerts/initiative-backtest-closing-alerts.md, Requirements

## Notes

- Decision: 2026-12-13 — tracer bullet is story 1 (setup, book, strategy and sweep adapter, unit tested): the riskiest abstraction.
- Decision: 2026-12-13 — no refactor sweep or end-to-end suite; the user wants few tokens and a small change (say if you want them).
