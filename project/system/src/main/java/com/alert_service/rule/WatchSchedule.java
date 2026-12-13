package com.alert_service.rule;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;

/**
 * Which pair of consecutive 22.5-minute quarters of 3-3 a range watch uses on each weekday of the trading day: the
 * first quarter captures the range, the second is watched for breaks. {@code 3-4} (3-3-3 captured, 3-3-4 watched) is
 * the default; {@code 2-3} and {@code 1-2} move both quarters earlier. Framework-free.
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

	/**
	 * @param labels weekday name (e.g. {@code MONDAY}) to window label (e.g. {@code 2-3}); missing days use the default
	 * @throws IllegalArgumentException for an unknown day or window
	 */
	public static WatchSchedule of(Map<String, String> labels) {
		if (labels == null) {
			return DEFAULT;
		}
		Map<DayOfWeek, Window> parsed = new EnumMap<>(DayOfWeek.class);
		labels.forEach((day, label) -> {
			try {
				parsed.put(DayOfWeek.valueOf(day.toUpperCase(Locale.ROOT)), Window.of(label));
			}
			catch (IllegalArgumentException ex) {
				throw new IllegalArgumentException("Invalid window for " + day + ": " + ex.getMessage());
			}
		});
		return new WatchSchedule(parsed);
	}

	public Window windowOn(LocalDate tradingDay) {
		return windows.getOrDefault(tradingDay.getDayOfWeek(), DEFAULT_WINDOW);
	}
}
