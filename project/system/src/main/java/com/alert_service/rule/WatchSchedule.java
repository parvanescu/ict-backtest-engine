package com.alert_service.rule;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Which pair of consecutive 22.5-minute quarters of 3-3 a range watch uses on each weekday of the trading day: the
 * first quarter captures the range, the second is watched for breaks. {@code 3-4} (3-3-3 captured, 3-3-4 watched) is
 * the default; {@code 2-3} and {@code 1-2} move both quarters earlier. Several windows can be used on one day: the
 * backtest runs one lane per window ({@link #byWindow}). Framework-free.
 */
public final class WatchSchedule {

	/** L3 block of 3-3-1; the quarters 1 to 4 of 3-3 are blocks 40 to 43. */
	static final int FIRST_BLOCK = 40;

	/** The quarter ({@code first}, 1 to 3) captured and the one after it, watched. */
	public record Window(int first) {

		public Window {
			if (first < 1 || first > 3) {
				throw new IllegalArgumentException("Window must be 1-2, 2-3 or 3-4");
			}
		}

		public static Window of(String label) {
			for (int first = 1; first <= 3; first++) {
				if ((first + "-" + (first + 1)).equals(label)) {
					return new Window(first);
				}
			}
			throw new IllegalArgumentException("Unknown window " + label + ", known: 1-2, 2-3, 3-4");
		}

		public String label() {
			return first + "-" + (first + 1);
		}

		/** L3 block whose bars build the range. */
		public int captureBlock() {
			return FIRST_BLOCK + first - 1;
		}

		/** L3 block whose bars are checked against the range. */
		public int watchBlock() {
			return captureBlock() + 1;
		}
	}

	public static final Window DEFAULT_WINDOW = new Window(3);
	public static final WatchSchedule DEFAULT = new WatchSchedule(Map.of());

	private final Map<DayOfWeek, Window> windows = new EnumMap<>(DayOfWeek.class);

	public WatchSchedule(Map<DayOfWeek, Window> windows) {
		this.windows.putAll(windows);
	}

	/** Every weekday uses {@code window}. */
	public static WatchSchedule all(Window window) {
		Map<DayOfWeek, Window> every = new EnumMap<>(DayOfWeek.class);
		for (DayOfWeek day : DayOfWeek.values()) {
			every.put(day, window);
		}
		return new WatchSchedule(every);
	}

	/**
	 * Groups the weekdays by the windows they use: window label to the weekdays that picked it. A weekday missing from
	 * {@code windows} uses the default; one with an empty list is not judged at all.
	 *
	 * @param windows weekday name (e.g. {@code MONDAY}) to window labels (e.g. {@code 2-3})
	 * @throws IllegalArgumentException for an unknown day or window
	 */
	public static Map<Window, Set<DayOfWeek>> byWindow(Map<String, List<String>> windows) {
		Map<DayOfWeek, List<String>> perDay = new EnumMap<>(DayOfWeek.class);
		if (windows != null) {
			windows.forEach((name, labels) -> {
				try {
					perDay.put(DayOfWeek.valueOf(name.toUpperCase(Locale.ROOT)), labels == null ? List.of() : labels);
				}
				catch (IllegalArgumentException ex) {
					throw new IllegalArgumentException("Unknown weekday " + name);
				}
			});
		}
		Map<Window, Set<DayOfWeek>> lanes = new TreeMap<>(Comparator.comparingInt(Window::first));
		for (DayOfWeek day : DayOfWeek.values()) {
			List<String> labels = perDay.getOrDefault(day, List.of(DEFAULT_WINDOW.label()));
			for (String label : labels) {
				lanes.computeIfAbsent(Window.of(label), w -> EnumSet.noneOf(DayOfWeek.class)).add(day);
			}
		}
		return lanes;
	}

	public Window windowOn(LocalDate tradingDay) {
		return windows.getOrDefault(tradingDay.getDayOfWeek(), DEFAULT_WINDOW);
	}
}
