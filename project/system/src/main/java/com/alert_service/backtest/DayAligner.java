package com.alert_service.backtest;

import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;

import com.alert_service.marketdata.OhlcvBar;
import com.alert_service.timegrid.TimeGrid;

/**
 * Turns the independent page chains of the instruments into whole trading days.
 * <p>
 * Every instrument has its own chain: a page gives the token of the next one, so pages of different instruments are
 * fetched in parallel and arrive in any order. A day is released only when every instrument that has bars on it has
 * delivered them. Days are told apart by the bars' own timestamps ({@link TimeGrid}), never by counting pages, so an
 * instrument that skips a day or has pages of a different size stays aligned with the others: it gets an empty list
 * for the days it has no bars on.
 * <p>
 * To know a day is complete the next page of the instrument must be seen too (a page may end in the middle of a
 * trading day), so each instrument is read one page ahead. Memory is about two days per instrument.
 * <p>
 * Not thread-safe: one caller at a time.
 */
final class DayAligner {

	private final BacktestAdapter adapter;
	private final TimeGrid grid;
	private final Executor executor;
	private final Map<String, Chain> chains = new TreeMap<>();

	DayAligner(BacktestAdapter adapter, TimeGrid grid, Collection<String> symbols, Executor executor) {
		this.adapter = adapter;
		this.grid = grid;
		this.executor = executor;
		Map<String, String> first = adapter.start(symbols);
		for (String symbol : symbols) {
			chains.put(symbol, new Chain(symbol, first.get(symbol)));
		}
	}

	/**
	 * @return the next trading day any instrument has bars on, or empty when every chain is exhausted
	 * @throws BacktestDataException if a page could not be fetched (the chain cannot go on without it) or holds
	 *                               invalid bars
	 */
	Optional<DayBatch> next() {
		fill();
		LocalDate day = chains.values()
			.stream()
			.filter(c -> !c.days.isEmpty())
			.map(c -> c.days.peekFirst().day())
			.min(LocalDate::compareTo)
			.orElse(null);
		if (day == null) {
			return Optional.empty();
		}
		Map<String, List<OhlcvBar>> bars = new TreeMap<>();
		chains.forEach((symbol, chain) -> {
			boolean has = !chain.days.isEmpty() && chain.days.peekFirst().day().equals(day);
			bars.put(symbol, has ? chain.days.pollFirst().bars() : List.of());
		});
		return Optional.of(new DayBatch(day, bars));
	}

	/** Reads every chain far enough that its first day is complete, the chains in parallel. */
	private void fill() {
		List<CompletableFuture<Void>> running = new ArrayList<>();
		for (Chain chain : chains.values()) {
			if (chain.needsPage()) {
				running.add(CompletableFuture.runAsync(chain::fill, executor));
			}
		}
		try {
			CompletableFuture.allOf(running.toArray(CompletableFuture[]::new)).join();
		}
		catch (CompletionException ex) {
			running.forEach(f -> f.cancel(true));
			Throwable cause = ex.getCause() == null ? ex : ex.getCause();
			throw cause instanceof BacktestDataException data ? data
					: new BacktestDataException(String.valueOf(cause.getMessage()), cause);
		}
	}

	private record DayBars(LocalDate day, List<OhlcvBar> bars) {
	}

	/** One instrument: the days read so far and the token of the next page. */
	private final class Chain {

		private final String symbol;
		private final Deque<DayBars> days = new ArrayDeque<>();
		private String next;

		private Chain(String symbol, String first) {
			this.symbol = symbol;
			this.next = first;
		}

		/** The first day is complete once a later day, or the end of the chain, is known. */
		private boolean needsPage() {
			return next != null && days.size() < 2;
		}

		private void fill() {
			while (needsPage()) {
				BacktestAdapter.Page page = adapter.page(symbol, next);
				next = page.next();
				append(page.bars());
			}
		}

		/** Adds the bars of a page, continuing the last day if the page starts in it. */
		private void append(List<OhlcvBar> bars) {
			for (OhlcvBar bar : bars) {
				if (!bar.symbol().equals(symbol)) {
					throw new BacktestDataException("Bar of " + bar.symbol() + " in the pages of " + symbol);
				}
				LocalDate day = dayOf(bar);
				DayBars last = days.peekLast();
				if (last != null && day.isBefore(last.day())) {
					throw new BacktestDataException(symbol + " bars go back from " + last.day() + " to " + day);
				}
				if (last == null || day.isAfter(last.day())) {
					last = new DayBars(day, new ArrayList<>());
					days.addLast(last);
				}
				last.bars().add(bar);
			}
		}

		private LocalDate dayOf(OhlcvBar bar) {
			try {
				return grid.position(bar.startInstant()).tradingDay();
			}
			catch (IllegalArgumentException ex) {
				throw new BacktestDataException(symbol + " bar at " + bar.startInstant() + ": " + ex.getMessage(), ex);
			}
		}
	}
}
