package com.alert_service.testing;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.alert_service.backtest.BacktestAdapter;
import com.alert_service.backtest.BacktestDataException;
import com.alert_service.marketdata.OhlcvBar;

/**
 * A history provider held in memory: each symbol has a list of pages, and the token of page {@code i} is
 * {@code SYMBOL#i}. A symbol without pages has no data. Pages can be made to fail, to count requests, and to block.
 */
public final class FakeBacktestAdapter implements BacktestAdapter {

	private final Map<String, List<List<OhlcvBar>>> pages;
	private final Set<String> failing = new HashSet<>();
	private final AtomicInteger requests = new AtomicInteger();
	private volatile Runnable beforePage = () -> {
	};

	public FakeBacktestAdapter(Map<String, List<List<OhlcvBar>>> pages) {
		this.pages = new HashMap<>(pages);
	}

	/** Page {@code index} of {@code symbol} fails when requested. */
	public FakeBacktestAdapter failing(String symbol, int index) {
		failing.add(token(symbol, index));
		return this;
	}

	/** Runs before every page is served, e.g. to wait for a latch. */
	public FakeBacktestAdapter beforeEachPage(Runnable action) {
		this.beforePage = action;
		return this;
	}

	public int pageRequests() {
		return requests.get();
	}

	private static String token(String symbol, int index) {
		return symbol + "#" + index;
	}

	@Override
	public Map<String, String> start(Collection<String> symbols) {
		Map<String, String> first = new HashMap<>();
		for (String symbol : symbols) {
			if (!pages.getOrDefault(symbol, List.of()).isEmpty()) {
				first.put(symbol, token(symbol, 0));
			}
		}
		return first;
	}

	@Override
	public Page page(String symbol, String token) {
		beforePage.run();
		requests.incrementAndGet();
		if (failing.contains(token)) {
			throw new BacktestDataException("No reply for " + symbol + " page " + token);
		}
		int index = Integer.parseInt(token.substring(token.indexOf('#') + 1));
		List<List<OhlcvBar>> all = pages.get(symbol);
		return new Page(all.get(index), index + 1 < all.size() ? token(symbol, index + 1) : null);
	}
}
