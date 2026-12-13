package com.alert_service.rule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

class WatchScheduleTest {

	private static final LocalDate MONDAY = LocalDate.of(2026, 10, 12);

	@Test
	void everyDayDefaultsToThreeFour() {
		WatchSchedule.Window window = WatchSchedule.DEFAULT.windowOn(MONDAY);
		assertThat(window.label()).isEqualTo("3-4");
		assertThat(window.captureBlock()).isEqualTo(42);
		assertThat(window.watchBlock()).isEqualTo(43);
	}

	@Test
	void eachWeekdayCanPickItsOwnWindow() {
		WatchSchedule schedule = WatchSchedule.of(Map.of("monday", "2-3", "TUESDAY", "1-2"));
		assertThat(schedule.windowOn(MONDAY).captureBlock()).isEqualTo(41);
		assertThat(schedule.windowOn(MONDAY.plusDays(1)).captureBlock()).isEqualTo(40);
		assertThat(schedule.windowOn(MONDAY.plusDays(1)).watchBlock()).isEqualTo(41);
		assertThat(schedule.windowOn(MONDAY.plusDays(2)).label()).isEqualTo("3-4");
	}

	@Test
	void unknownDaysAndWindowsAreRejected() {
		assertThatIllegalArgumentException().isThrownBy(() -> WatchSchedule.of(Map.of("MONDAY", "4-5")));
		assertThatIllegalArgumentException().isThrownBy(() -> WatchSchedule.of(Map.of("FUNDAY", "3-4")));
	}
}
