package com.alert_service.backtest;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * The parent row of a backtested day. The alerts themselves are fetched separately.
 *
 * @param bars        bars processed per requested symbol (0 for a symbol the provider sent nothing for)
 * @param signals     messages the rules emitted that day
 * @param reports     those of kind REPORT, the alerts users look at
 * @param byRule      signals per rule key
 * @param firstSignal ISO-8601 UTC time of the bar behind the first signal
 * @param durationMs  time spent running the day, fetch excluded
 * @param missing     symbols without any bar that day; the rules cannot judge the day without them
 * @param error       why the day failed
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record DayResult(LocalDate day, DayStatus status, Map<String, Integer> bars, int signals, int reports,
		Map<String, Integer> byRule, String firstSignal, long durationMs, List<String> missing, String error) {

	public static DayResult running(LocalDate day, Map<String, Integer> bars, List<String> missing) {
		return new DayResult(day, DayStatus.RUNNING, bars, 0, 0, Map.of(), null, 0, missing, null);
	}

	public static DayResult failed(LocalDate day, Map<String, Integer> bars, List<String> missing, String error) {
		return new DayResult(day, DayStatus.FAILED, bars, 0, 0, Map.of(), null, 0, missing, error);
	}
}
