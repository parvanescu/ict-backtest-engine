package com.alert_service.backtest;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import com.alert_service.marketdata.OhlcvBar;

/**
 * Publishes the bars of a day in one global time order: by {@code startTime}, ties broken by symbol, so the order
 * rules see (and therefore their results) is the same on every run. Each symbol's own list must already be in
 * time order, as the market data contract requires of live adapters.
 */
final class DayFeeder {

	/** How many bars are published between two checks of the cancel flag. */
	private static final int CANCEL_CHECK_INTERVAL = 4096;

	private DayFeeder() {
	}

	/**
	 * @return the number of bars published
	 * @throws BacktestDataException for a bar of another symbol than its list, or out of order within its list
	 */
	static long feed(DayBatch batch, Consumer<OhlcvBar> sink, BooleanSupplier cancelled) {
		PriorityQueue<Cursor> heads = new PriorityQueue<>(
				Comparator.<Cursor>comparingLong(c -> c.current().startTime()).thenComparing(c -> c.symbol));
		for (Map.Entry<String, List<OhlcvBar>> entry : batch.bars().entrySet()) {
			if (!entry.getValue().isEmpty()) {
				heads.add(new Cursor(entry.getKey(), entry.getValue()));
			}
		}
		long published = 0;
		while (!heads.isEmpty()) {
			if (published % CANCEL_CHECK_INTERVAL == 0 && cancelled.getAsBoolean()) {
				break;
			}
			Cursor cursor = heads.poll();
			sink.accept(cursor.current());
			published++;
			if (cursor.advance()) {
				heads.add(cursor);
			}
		}
		return published;
	}

	private static final class Cursor {

		private final String symbol;
		private final List<OhlcvBar> bars;
		private int index;

		private Cursor(String symbol, List<OhlcvBar> bars) {
			this.symbol = symbol;
			this.bars = bars;
			check(0);
		}

		private OhlcvBar current() {
			return bars.get(index);
		}

		private boolean advance() {
			index++;
			if (index >= bars.size()) {
				return false;
			}
			check(index);
			return true;
		}

		private void check(int i) {
			OhlcvBar bar = bars.get(i);
			if (!bar.symbol().equals(symbol)) {
				throw new BacktestDataException("Bar of " + bar.symbol() + " in the list of " + symbol);
			}
			if (i > 0 && bar.startTime() < bars.get(i - 1).startTime()) {
				throw new BacktestDataException(symbol + " bars out of order at index " + i);
			}
		}
	}
}
