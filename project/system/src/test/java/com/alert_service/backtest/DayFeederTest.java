package com.alert_service.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.alert_service.marketdata.OhlcvBar;
import com.alert_service.testing.Bars;

class DayFeederTest {

	private static final LocalDate DAY = LocalDate.of(2026, 10, 12);

	private static OhlcvBar bar(String symbol, int second) {
		return Bars.bar(symbol, "2026-10-12T14:00:%02dZ".formatted(second), "100");
	}

	private static List<String> feed(Map<String, List<OhlcvBar>> bars) {
		List<String> order = new ArrayList<>();
		DayFeeder.feed(new DayBatch(DAY, bars), b -> order.add(b.symbol() + b.startInstant().getEpochSecond() % 60),
				() -> false);
		return order;
	}

	@Test
	void interleavesSymbolsInTimeOrderAndBreaksTiesBySymbol() {
		List<String> order = feed(Map.of(
				"NQ", List.of(bar("NQ", 0), bar("NQ", 1), bar("NQ", 3)),
				"ES", List.of(bar("ES", 0), bar("ES", 2)),
				"YM", List.of(bar("YM", 1))));

		assertThat(order).containsExactly("ES0", "NQ0", "NQ1", "YM1", "ES2", "NQ3");
	}

	@Test
	void emptyListsAndEmptyDaysFeedNothing() {
		assertThat(feed(Map.of("ES", List.of(), "NQ", List.of()))).isEmpty();
	}

	@Test
	void aSymbolWithGapsIsFine() {
		assertThat(feed(Map.of("ES", List.of(bar("ES", 0), bar("ES", 30))))).containsExactly("ES0", "ES30");
	}

	@Test
	void barsOutOfOrderWithinASymbolAreRejected() {
		assertThatExceptionOfType(BacktestDataException.class)
			.isThrownBy(() -> feed(Map.of("ES", List.of(bar("ES", 5), bar("ES", 4)))))
			.withMessageContaining("out of order");
	}

	@Test
	void aBarOfAnotherSymbolIsRejected() {
		assertThatExceptionOfType(BacktestDataException.class)
			.isThrownBy(() -> feed(Map.of("ES", List.of(bar("NQ", 0)))))
			.withMessageContaining("NQ");
	}

	@Test
	void stopsWhenCancelled() {
		List<OhlcvBar> many = new ArrayList<>();
		for (int i = 0; i < 10_000; i++) {
			many.add(Bars.bar("ES", java.time.Instant.parse("2026-10-12T14:00:00Z").plusSeconds(i).toString(), "100"));
		}
		long published = DayFeeder.feed(new DayBatch(DAY, Map.of("ES", many)), b -> {
		}, () -> true);

		assertThat(published).isZero();
	}
}
