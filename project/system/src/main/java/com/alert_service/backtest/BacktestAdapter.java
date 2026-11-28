package com.alert_service.backtest;

import java.util.Collection;
import java.util.List;
import java.util.Map;

import com.alert_service.marketdata.OhlcvBar;

/**
 * Source of historical bars for the backtest. The provider alone decides what exists: the service never names a
 * date, it asks for the first page of each instrument and follows the {@code next} token of every page until there
 * is none. A page is what the provider chooses to send, normally one trading day of one instrument.
 * <p>
 * Contract with the provider: {@code documents/implementation_strategy/06_market_data_contract.md}.
 */
public interface BacktestAdapter {

	/** Whether a history provider is configured; without one no run can start. */
	default boolean available() {
		return true;
	}

	/**
	 * Asks the provider what it has for {@code symbols}.
	 *
	 * @return the token of the first page of each symbol the provider has data for; a symbol without data is absent
	 * @throws BacktestDataException if the provider could not be reached or answered with an error
	 */
	Map<String, String> start(Collection<String> symbols);

	/**
	 * Fetches one page. The same token always gives the same page, so a lost reply can be asked again.
	 *
	 * @throws BacktestDataException if the page could not be obtained or is invalid
	 */
	Page page(String symbol, String token);

	/**
	 * @param bars the bars of one symbol in time order; may be empty
	 * @param next the token of the next page, or null if this was the last one
	 */
	record Page(List<OhlcvBar> bars, String next) {

		public Page {
			bars = List.copyOf(bars);
		}
	}
}
