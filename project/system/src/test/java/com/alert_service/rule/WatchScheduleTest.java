package com.alert_service.rule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.alert_service.rule.WatchSchedule.Window;

class WatchScheduleTest {

	private static final LocalDate MONDAY = LocalDate.of(2026, 10, 12);

	@Test
	void everyDayDefaultsToThreeFour() {
		Window window = WatchSchedule.DEFAULT.windowOn(MONDAY);
		assertThat(window.label()).isEqualTo("3-4");
		assertThat(window.captureBlock()).isEqualTo(42);
		assertThat(window.watchBlock()).isEqualTo(43);
	}

	@Test
	void aWindowMapsToItsQuarters() {
		assertThat(Window.of("2-3").captureBlock()).isEqualTo(41);
		assertThat(Window.of("1-2").captureBlock()).isEqualTo(40);
		assertThat(Window.of("1-2").watchBlock()).isEqualTo(41);
		assertThat(WatchSchedule.all(Window.of("1-2")).windowOn(MONDAY.plusDays(3)).label()).isEqualTo("1-2");
	}

	@Test
	void weekdaysAreGroupedByTheWindowsTheyPicked() {
		var lanes = WatchSchedule.byWindow(Map.of("monday", List.of("2-3", "3-4"), "TUESDAY", List.of("1-2"),
				"FRIDAY", List.of()));

		assertThat(lanes.get(Window.of("2-3"))).containsExactly(DayOfWeek.MONDAY);
		assertThat(lanes.get(Window.of("1-2"))).containsExactly(DayOfWeek.TUESDAY);
		assertThat(lanes.get(Window.of("3-4"))).containsExactly(DayOfWeek.MONDAY, DayOfWeek.WEDNESDAY,
				DayOfWeek.THURSDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY);
	}

	@Test
	void unknownDaysAndWindowsAreRejected() {
		assertThatIllegalArgumentException().isThrownBy(() -> WatchSchedule.byWindow(Map.of("MONDAY", List.of("4-5"))));
		assertThatIllegalArgumentException().isThrownBy(() -> WatchSchedule.byWindow(Map.of("FUNDAY", List.of("3-4"))));
	}
}
