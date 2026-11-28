package com.alert_service.backtest;

import java.time.LocalDate;
import java.util.Collection;

/**
 * Source of historical bars for the backtest: one call returns a whole trading day for every requested symbol.
 * Implementations are free to split the transfer; the caller only sees complete lists.
 */
public interface BacktestAdapter {

	/** Whether a history service is configured; without one no run can start. */
	default boolean available() {
		return true;
	}

	/**
	 * @return the day's bars; a day without trading returns empty lists
	 * @throws BacktestDataException if the data could not be obtained or is invalid
	 */
	DayBatch fetchDay(LocalDate day, Collection<String> symbols);
}
