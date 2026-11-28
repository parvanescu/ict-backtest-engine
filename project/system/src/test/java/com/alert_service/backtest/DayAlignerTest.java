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
import com.alert_service.testing.FakeBacktestAdapter;
import com.alert_service.timegrid.TimeGrid;

/** Days are told apart by the bars' own timestamps, whatever the shape of the provider's pages. */
class DayAlignerTest {

	private static final LocalDate MON = LocalDate.of(2026, 10, 12);
	private static final LocalDate TUE = LocalDate.of(2026, 10, 13);
	private static final LocalDate WED = LocalDate.of(2026, 10, 14);
	private static final List<String> SYMBOLS = List.of("ES", "NQ");

	/** A bar at 10:00:ss New York on {@code day} (14:00 UTC, EDT). */
	private static OhlcvBar bar(String symbol, LocalDate day, int second) {
		return Bars.bar(symbol, "%sT14:00:%02dZ".formatted(day, second), "100");
	}

	private static List<OhlcvBar> bars(String symbol, LocalDate day, int from, int to) {
		List<OhlcvBar> list = new ArrayList<>();
		for (int s = from; s < to; s++) {
			list.add(bar(symbol, day, s));
		}
		return list;
	}

	private static DayAligner aligner(FakeBacktestAdapter adapter) {
		return new DayAligner(adapter, TimeGrid.cme(), SYMBOLS, Runnable::run);
	}

	private static List<DayBatch> all(DayAligner aligner) {
		List<DayBatch> days = new ArrayList<>();
		for (var day = aligner.next(); day.isPresent(); day = aligner.next()) {
			days.add(day.get());
		}
		return days;
	}

	@Test
	void pagesOfDifferentShapesMeetOnTheSameTradingDays() {
		// ES sends one page per day; NQ sends both days in a single page.
		DayAligner aligner = aligner(new FakeBacktestAdapter(Map.of(
				"ES", List.of(bars("ES", MON, 0, 3), bars("ES", TUE, 0, 2)),
				"NQ", List.of(concat(bars("NQ", MON, 0, 3), bars("NQ", TUE, 0, 2))))));

		List<DayBatch> days = all(aligner);

		assertThat(days).extracting(DayBatch::day).containsExactly(MON, TUE);
		assertThat(days.get(0).bars().get("ES")).hasSize(3);
		assertThat(days.get(0).bars().get("NQ")).hasSize(3);
		assertThat(days.get(1).bars().get("ES")).hasSize(2);
		assertThat(days.get(1).bars().get("NQ")).hasSize(2);
		assertThat(days).allSatisfy(d -> assertThat(d.missing()).isEmpty());
	}

	@Test
	void aPageEndingInTheMiddleOfADayContinuesIntoTheNextPage() {
		DayAligner aligner = aligner(new FakeBacktestAdapter(Map.of(
				"ES", List.of(bars("ES", MON, 0, 3), bars("ES", MON, 3, 5), bars("ES", TUE, 0, 1)),
				"NQ", List.of(bars("NQ", MON, 0, 5), bars("NQ", TUE, 0, 1)))));

		List<DayBatch> days = all(aligner);

		assertThat(days).extracting(DayBatch::day).containsExactly(MON, TUE);
		assertThat(days.get(0).bars().get("ES")).hasSize(5);
		assertThat(days.get(0).bars().get("ES")).extracting(OhlcvBar::startTime).isSorted();
	}

	@Test
	void anInstrumentThatSkipsADayGetsAnEmptyListAndIsReportedMissing() {
		DayAligner aligner = aligner(new FakeBacktestAdapter(Map.of(
				"ES", List.of(bars("ES", MON, 0, 2), bars("ES", TUE, 0, 2), bars("ES", WED, 0, 2)),
				"NQ", List.of(bars("NQ", MON, 0, 2), bars("NQ", WED, 0, 2)))));

		List<DayBatch> days = all(aligner);

		assertThat(days).extracting(DayBatch::day).containsExactly(MON, TUE, WED);
		assertThat(days.get(1).bars().get("NQ")).isEmpty();
		assertThat(days.get(1).missing()).containsExactly("NQ");
		assertThat(days.get(2).bars().get("NQ")).hasSize(2);
	}

	@Test
	void anInstrumentWhoseChainEndsEarlyIsEmptyAfterwards() {
		DayAligner aligner = aligner(new FakeBacktestAdapter(Map.of(
				"ES", List.of(bars("ES", MON, 0, 2), bars("ES", TUE, 0, 2)),
				"NQ", List.of(bars("NQ", MON, 0, 2)))));

		List<DayBatch> days = all(aligner);

		assertThat(days).extracting(DayBatch::day).containsExactly(MON, TUE);
		assertThat(days.get(1).missing()).containsExactly("NQ");
	}

	@Test
	void aSymbolTheProviderHasNothingForIsAlwaysMissing() {
		DayAligner aligner = aligner(new FakeBacktestAdapter(Map.of("ES", List.of(bars("ES", MON, 0, 2)))));

		List<DayBatch> days = all(aligner);

		assertThat(days).hasSize(1);
		assertThat(days.getFirst().missing()).containsExactly("NQ");
	}

	@Test
	void anEmptyProviderHasNoDaysAndAnEmptyPageIsSkipped() {
		assertThat(all(aligner(new FakeBacktestAdapter(Map.of())))).isEmpty();

		DayAligner withEmptyPage = aligner(new FakeBacktestAdapter(Map.of(
				"ES", List.of(List.of(), bars("ES", MON, 0, 2)), "NQ", List.of(bars("NQ", MON, 0, 2)))));
		assertThat(all(withEmptyPage)).extracting(DayBatch::day).containsExactly(MON);
	}

	@Test
	void aPageThatCannotBeFetchedEndsTheChain() {
		FakeBacktestAdapter adapter = new FakeBacktestAdapter(Map.of(
				"ES", List.of(bars("ES", MON, 0, 2), bars("ES", TUE, 0, 2)),
				"NQ", List.of(bars("NQ", MON, 0, 2), bars("NQ", TUE, 0, 2)))).failing("ES", 1);
		DayAligner aligner = aligner(adapter);

		assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> all(aligner))
			.withMessageContaining("ES#1");
	}

	@Test
	void barsGoingBackInTimeOrOfAnotherSymbolAreRejected() {
		DayAligner back = aligner(new FakeBacktestAdapter(Map.of(
				"ES", List.of(bars("ES", TUE, 0, 2), bars("ES", MON, 0, 2)), "NQ", List.of())));
		assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> all(back))
			.withMessageContaining("go back");

		DayAligner wrong = aligner(new FakeBacktestAdapter(Map.of(
				"ES", List.of(List.of(bar("NQ", MON, 0))), "NQ", List.of())));
		assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> all(wrong))
			.withMessageContaining("NQ in the pages of ES");
	}

	@Test
	void anInstrumentIsNeverReadMoreThanOnePageAhead() {
		FakeBacktestAdapter adapter = new FakeBacktestAdapter(Map.of(
				"ES", List.of(bars("ES", MON, 0, 1), bars("ES", TUE, 0, 1), bars("ES", WED, 0, 1)),
				"NQ", List.of(bars("NQ", MON, 0, 1), bars("NQ", TUE, 0, 1), bars("NQ", WED, 0, 1))));
		DayAligner aligner = aligner(adapter);

		aligner.next();

		// Monday released: Monday's and Tuesday's page of each symbol were read to know Monday is complete.
		assertThat(adapter.pageRequests()).isEqualTo(4);
	}

	private static List<OhlcvBar> concat(List<OhlcvBar> a, List<OhlcvBar> b) {
		List<OhlcvBar> both = new ArrayList<>(a);
		both.addAll(b);
		return both;
	}
}
