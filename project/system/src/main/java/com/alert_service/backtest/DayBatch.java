package com.alert_service.backtest;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.alert_service.marketdata.OhlcvBar;

/**
 * The bars of one trading day, one list per requested symbol, each in time order. A symbol the provider had nothing
 * for on that day has an empty list.
 *
 * @param day the trading day, as {@code TimeGrid} labels it, worked out from the bars' timestamps
 */
public record DayBatch(LocalDate day, Map<String, List<OhlcvBar>> bars) {

	public DayBatch {
		bars = Map.copyOf(bars);
	}

	public int barCount() {
		return bars.values().stream().mapToInt(List::size).sum();
	}

	/** The symbols without any bar this day, sorted. */
	public List<String> missing() {
		return bars.entrySet().stream().filter(e -> e.getValue().isEmpty()).map(Map.Entry::getKey).sorted().toList();
	}
}
