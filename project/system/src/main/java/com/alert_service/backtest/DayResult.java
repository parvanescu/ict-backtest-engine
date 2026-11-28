package com.alert_service.backtest;

import java.time.LocalDate;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The parent row of a backtested day. The alerts themselves are fetched separately.
 *
 * @param bars        bars processed per symbol
 * @param signals     messages the rules emitted that day
 * @param reports     those of kind REPORT, the alerts users look at
 * @param byRule      signals per rule key
 * @param firstSignal ISO-8601 UTC time of the bar behind the first signal
 * @param durationMs  time spent running the day, fetch excluded
 * @param error       why the day failed
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DayResult(LocalDate day, DayStatus status, Map<String, Integer> bars, int signals, int reports,
		Map<String, Integer> byRule, String firstSignal, long durationMs, String error) {

	public static DayResult pending(LocalDate day) {
		return new DayResult(day, DayStatus.PENDING, Map.of(), 0, 0, Map.of(), null, 0, null);
	}

	public DayResult withStatus(DayStatus newStatus) {
		return new DayResult(day, newStatus, bars, signals, reports, byRule, firstSignal, durationMs, error);
	}

	public static DayResult failed(LocalDate day, String error) {
		return new DayResult(day, DayStatus.FAILED, Map.of(), 0, 0, Map.of(), null, 0, error);
	}
}
