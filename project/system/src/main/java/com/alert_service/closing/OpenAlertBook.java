package com.alert_service.closing;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

import com.alert_service.marketdata.OhlcvBar;

/**
 * The alerts being followed in one run, and the bars to check them with. Single-threaded (the run's thread). A
 * setup can arrive after bars of its own instrument that it must still see, so the last bars are kept per symbol and
 * replayed on {@link #add}. Framework-free.
 */
public final class OpenAlertBook {

	static final int RECENT_BARS = 128;

	private final ClosingStrategy strategy;
	private final Map<String, List<OpenAlert>> open = new HashMap<>();
	private final Map<String, Deque<OhlcvBar>> recent = new HashMap<>();

	public OpenAlertBook(ClosingStrategy strategy) {
		this.strategy = strategy;
	}

	/** Starts following {@code setup}; returns its outcome at once if bars already seen end it. */
	public List<ClosingOutcome> add(TrackedSetup setup) {
		OpenAlert alert = new OpenAlert(setup);
		List<ClosingOutcome> ended = new ArrayList<>();
		for (OhlcvBar bar : recent.getOrDefault(setup.symbol(), new ArrayDeque<>())) {
			if (bar.startInstant().isAfter(setup.referenceTime())) {
				var outcome = strategy.onBar(alert, bar);
				if (outcome.isPresent()) {
					return List.of(outcome.get());
				}
				alert.seen(bar);
			}
		}
		open.computeIfAbsent(setup.symbol(), s -> new ArrayList<>()).add(alert);
		return ended;
	}

	/** Checks the open alerts of the bar's instrument; returns those that ended. */
	public List<ClosingOutcome> onBar(OhlcvBar bar) {
		Deque<OhlcvBar> bars = recent.computeIfAbsent(bar.symbol(), s -> new ArrayDeque<>());
		bars.addLast(bar);
		if (bars.size() > RECENT_BARS) {
			bars.removeFirst();
		}
		List<ClosingOutcome> ended = new ArrayList<>();
		List<OpenAlert> alerts = open.get(bar.symbol());
		if (alerts == null) {
			return ended;
		}
		for (Iterator<OpenAlert> it = alerts.iterator(); it.hasNext();) {
			OpenAlert alert = it.next();
			var outcome = strategy.onBar(alert, bar);
			if (outcome.isPresent()) {
				ended.add(outcome.get());
				it.remove();
			}
			else {
				alert.seen(bar);
			}
		}
		return ended;
	}

	/** Ends every alert still open (the day's bars ran out). */
	public List<ClosingOutcome> drain() {
		List<ClosingOutcome> ended = new ArrayList<>();
		open.values().forEach(alerts -> alerts.forEach(alert -> ended.add(strategy.onDataEnd(alert))));
		open.clear();
		recent.clear();
		return ended;
	}
}
