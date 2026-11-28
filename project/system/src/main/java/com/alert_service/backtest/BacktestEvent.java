package com.alert_service.backtest;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * A progress message of a run: the new state of a day, of the run, or both. Clients that subscribe after the run
 * started fetch the run once to catch up and then merge these.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record BacktestEvent(String runId, RunStatus status, String error, DayResult day) {
}
