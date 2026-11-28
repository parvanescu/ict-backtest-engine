package com.alert_service.backtest;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import com.alert_service.marketdata.OhlcvBar;

/**
 * The bars of one trading day, one list per requested symbol, each in time order. A symbol with no bars has an
 * empty list.
 *
 * @param day the trading day, as {@code TimeGrid} labels it
 */
public record DayBatch(LocalDate day, Map<String, List<OhlcvBar>> bars) {

	public DayBatch {
		bars = Map.copyOf(bars);
	}

	public boolean isEmpty() {
		return bars.values().stream().allMatch(List::isEmpty);
	}

	public int barCount() {
		return bars.values().stream().mapToInt(List::size).sum();
	}
}
