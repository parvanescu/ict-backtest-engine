package com.alert_service.backtest;

import java.time.Instant;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/** A snapshot of one run: its settings, its state, and one row per day. */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BacktestRun(String runId, BacktestConfig config, RunStatus status, Instant startedAt,
		Instant finishedAt, String error, List<DayResult> days) {
}
