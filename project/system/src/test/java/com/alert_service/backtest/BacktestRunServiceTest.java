package com.alert_service.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import com.alert_service.demo.Scenario;
import com.alert_service.demo.ScenarioPlayer;
import com.alert_service.demo.Scenarios;
import com.alert_service.closing.RangeLevelStrategyFactory;
import com.alert_service.marketdata.OhlcvBar;
import com.alert_service.marketdata.OhlcvJsonDecoder;
import com.alert_service.rule.aggregate.sequencerangesweep.SequenceRangeSweepFactory;
import com.alert_service.rule.basic.rangebreak.RangeBreakWatchFactory;
import com.alert_service.signal.Signal;
import com.alert_service.testing.FakeBacktestAdapter;
import com.alert_service.timegrid.TimeGrid;

import tools.jackson.databind.json.JsonMapper;

/** The backtest runs the same rules as live, on whatever days the provider sends. */
class BacktestRunServiceTest {

	private static final LocalDate MON = LocalDate.of(2026, 10, 12);
	private static final LocalDate TUE = LocalDate.of(2026, 10, 13);
	private static final LocalDate WED = LocalDate.of(2026, 10, 14);
	private static final List<String> SYMBOLS = List.of("ES", "NQ", "RTY", "YM");

	private static final Map<String, Set<String>> EXPECTED = Map.of(
			"low-sweep", Set.of("ES@10:12:40", "RTY@10:12:40"),
			"high-sweep", Set.of("YM@10:15:20", "RTY@10:15:20"),
			"no-event", Set.of(),
			"repeat-triggers", Set.of("ES@10:12:40", "RTY@10:12:40", "YM@10:20:15"));

	private final List<BacktestEvent> events = new CopyOnWriteArrayList<>();
	private final List<BacktestRunService> services = new ArrayList<>();

	@AfterEach
	void close() {
		services.forEach(BacktestRunService::close);
	}

	static List<Scenario> scenarios() {
		return Scenarios.ALL;
	}

	private BacktestRunService service(BacktestAdapter adapter) {
		BacktestRunService service = new BacktestRunService(List.of(new RangeBreakWatchFactory(TimeGrid.cme())),
				List.of(new SequenceRangeSweepFactory()), List.of(new OhlcvJsonDecoder(JsonMapper.builder().build())),
				List.of(new RangeLevelStrategyFactory()), adapter, new InMemoryBacktestResultStore(5), events::add, TimeGrid.cme());
		services.add(service);
		return service;
	}

	/** One page per day for every symbol: the scenario played on each day of {@code days}. */
	private static FakeBacktestAdapter provider(Map<LocalDate, Scenario> days, List<String> missing) {
		Map<String, List<List<OhlcvBar>>> pages = new HashMap<>();
		new java.util.TreeMap<>(days).forEach((day, scenario) -> {
			Map<String, List<OhlcvBar>> bars = new HashMap<>();
			try {
				ScenarioPlayer.play(scenario, day, 42, bar -> bars.computeIfAbsent(bar.symbol(), k -> new ArrayList<>()).add(bar));
			}
			catch (InterruptedException ex) {
				Thread.currentThread().interrupt();
				throw new IllegalStateException(ex);
			}
			bars.forEach((symbol, list) -> {
				if (!missing.contains(symbol + "@" + day)) {
					pages.computeIfAbsent(symbol, k -> new ArrayList<>()).add(list);
				}
			});
		});
		return new FakeBacktestAdapter(pages);
	}

	private BacktestRun await(BacktestRunService service, String runId) throws InterruptedException {
		long deadline = System.nanoTime() + Duration.ofSeconds(60).toNanos();
		while (System.nanoTime() < deadline) {
			BacktestRun run = service.run(runId).orElseThrow();
			if (run.status() != RunStatus.RUNNING) {
				return run;
			}
			Thread.sleep(20);
		}
		throw new AssertionError("Run did not finish");
	}

	private static BacktestConfig config() {
		return new BacktestConfig(SYMBOLS, List.of("SEQUENCE_RANGE_SWEEP"));
	}

	private static Set<String> sweepEvents(List<Signal> signals) {
		Set<String> found = new TreeSet<>();
		for (Signal signal : signals) {
			if ("RANGE_SWEEP_EVENT".equals(signal.code())) {
				found.add(signal.scope().getFirst() + "@"
						+ Instant.parse(signal.eventTime()).atZone(TimeGrid.NEW_YORK).toLocalTime());
			}
		}
		return found;
	}

	@ParameterizedTest
	@MethodSource("scenarios")
	void aReplayedDayProducesTheExpectedEvents(Scenario scenario) throws Exception {
		BacktestRunService service = service(provider(Map.of(MON, scenario), List.of()));

		BacktestRun started = service.start(config());
		assertThat(started.days()).isEmpty();
		BacktestRun run = await(service, started.runId());

		assertThat(run.status()).isEqualTo(RunStatus.DONE);
		assertThat(run.days()).hasSize(1);
		DayResult day = run.days().getFirst();
		assertThat(day.day()).isEqualTo(MON);
		assertThat(day.status()).isEqualTo(DayStatus.DONE);
		assertThat(day.bars()).containsOnlyKeys(SYMBOLS).containsValue(5_400);
		assertThat(day.missing()).isEmpty();
		assertThat(day.signals()).isPositive();
		assertThat(day.byRule()).containsOnlyKeys("SEQUENCE_RANGE_SWEEP[ES,NQ,RTY,YM]");

		List<Signal> signals = service.signals(run.runId(), MON).orElseThrow();
		assertThat(signals).hasSize(day.signals());
		assertThat(signals).extracting(Signal::id).doesNotHaveDuplicates();
		assertThat(sweepEvents(signals)).containsExactlyInAnyOrderElementsOf(EXPECTED.get(scenario.id()));
		assertThat(events.stream().filter(e -> e.day() != null).map(e -> e.day().status()))
			.containsExactly(DayStatus.RUNNING, DayStatus.DONE);
		assertThat(events).extracting(BacktestEvent::status).contains(RunStatus.DONE);
	}

	@Test
	void everyQualifiedAlertGetsAResolutionWhenAClosingStrategyIsChosen() throws Exception {
		BacktestRunService service = service(provider(Map.of(MON, Scenarios.ALL.getFirst()), List.of()));
		BacktestConfig config = new BacktestConfig(SYMBOLS, List.of("SEQUENCE_RANGE_SWEEP"),
				new BacktestConfig.Closing("RANGE_LEVELS", Map.of()));

		BacktestRun run = await(service, service.start(config).runId());

		List<Signal> signals = service.signals(run.runId(), MON).orElseThrow();
		Set<String> resolutions = new TreeSet<>(Set.of("LEVEL_BROKEN", "LEVEL_REACHED", "WINDOW_ENDED", "DATA_ENDED"));
		long events = signals.stream().filter(s -> "RANGE_SWEEP_EVENT".equals(s.code())).count();
		long resolved = signals.stream().filter(s -> resolutions.contains(s.code())).count();
		assertThat(events).isPositive();
		assertThat(resolved).isEqualTo(events);
		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> service.start(
				new BacktestConfig(SYMBOLS, List.of("SEQUENCE_RANGE_SWEEP"), new BacktestConfig.Closing("NOPE", null))));
	}

	@Test
	void aWindowForADayIsValidatedAndChangesWhatTheRuleJudges() throws Exception {
		BacktestRunService service = service(provider(Map.of(MON, Scenarios.ALL.getFirst()), List.of()));
		assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> service.start(
				new BacktestConfig(SYMBOLS, List.of("SEQUENCE_RANGE_SWEEP"), null, Map.of("MONDAY", List.of("9-9")))));

		// 2-3 on Monday: the scenario starts at 3-3-2, too late to capture it, so the day cannot be judged
		BacktestRun run = await(service, service.start(
				new BacktestConfig(SYMBOLS, List.of("SEQUENCE_RANGE_SWEEP"), null, Map.of("MONDAY", List.of("2-3")))).runId());

		assertThat(sweepEvents(service.signals(run.runId(), MON).orElseThrow())).isEmpty();

		// 3-4 and 2-3 together: the 3-4 lane judges the day, the 2-3 lane cannot; each signal carries its window
		BacktestRun both = await(service, service.start(new BacktestConfig(SYMBOLS, List.of("SEQUENCE_RANGE_SWEEP"),
				new BacktestConfig.Closing("RANGE_LEVELS", Map.of()), Map.of("MONDAY", List.of("2-3", "3-4")))).runId());
		List<Signal> signals = service.signals(both.runId(), MON).orElseThrow();
		assertThat(sweepEvents(signals)).isNotEmpty();
		assertThat(signals).allSatisfy(s -> assertThat(s.evidence()).containsKey("window"));
		assertThat(signals).filteredOn(s -> "RANGE_SWEEP_EVENT".equals(s.code()))
			.allSatisfy(s -> assertThat(s.evidence()).containsEntry("window", "3-4"));
		assertThat(signals).filteredOn(s -> "INVALID_WINDOW".equals(s.code()))
			.allSatisfy(s -> assertThat(s.evidence()).containsEntry("window", "2-3"));
		assertThat(run.config().windows()).containsEntry("MONDAY", List.of("2-3"));
	}

	@Test
	void theProviderDecidesWhichDaysExistAndEachSendsOnlyThose() throws Exception {
		Scenario low = Scenarios.byId("low-sweep").orElseThrow();
		Scenario high = Scenarios.byId("high-sweep").orElseThrow();
		// Monday and Wednesday only: no row for Tuesday, the service never asked for dates.
		BacktestRunService service = service(provider(new LinkedHashMap<>(Map.of(MON, low, WED, high)), List.of()));

		BacktestRun run = await(service, service.start(config()).runId());

		assertThat(run.status()).isEqualTo(RunStatus.DONE);
		assertThat(run.days()).extracting(DayResult::day).containsExactly(MON, WED);
		assertThat(sweepEvents(service.signals(run.runId(), MON).orElseThrow())).containsExactlyInAnyOrder("ES@10:12:40",
				"RTY@10:12:40");
		assertThat(sweepEvents(service.signals(run.runId(), WED).orElseThrow())).containsExactlyInAnyOrder("YM@10:15:20",
				"RTY@10:15:20");
	}

	@Test
	void aSymbolWithoutBarsOnADayIsReportedMissingAndTheRunGoesOn() throws Exception {
		Scenario low = Scenarios.byId("low-sweep").orElseThrow();
		BacktestRunService service = service(
				provider(new LinkedHashMap<>(Map.of(MON, low, TUE, low)), List.of("RTY@" + MON)));

		BacktestRun run = await(service, service.start(config()).runId());

		assertThat(run.status()).isEqualTo(RunStatus.DONE);
		DayResult monday = run.days().get(0);
		assertThat(monday.missing()).containsExactly("RTY");
		assertThat(monday.bars().get("RTY")).isZero();
		assertThat(monday.status()).isEqualTo(DayStatus.DONE);
		assertThat(run.days().get(1).missing()).isEmpty();
	}

	@Test
	void aLostPageEndsTheRunButKeepsTheDaysAlreadyDone() throws Exception {
		Scenario low = Scenarios.byId("low-sweep").orElseThrow();
		// ES's page for the second day fails: the chain has no next token, so the run cannot go on.
		BacktestRunService service = service(
				provider(new LinkedHashMap<>(Map.of(MON, low, TUE, low, WED, low)), List.of()).failing("ES", 1));

		BacktestRun run = await(service, service.start(config()).runId());

		assertThat(run.status()).isEqualTo(RunStatus.FAILED);
		assertThat(run.error()).contains("ES#1");
		assertThat(run.days()).extracting(DayResult::status).doesNotContain(DayStatus.RUNNING);
		assertThat(events).extracting(BacktestEvent::status).contains(RunStatus.FAILED);
	}

	@Test
	void twoRunsDoNotShareRuleState() throws Exception {
		Scenario scenario = Scenarios.byId("low-sweep").orElseThrow();
		BacktestRunService service = service(provider(Map.of(MON, scenario), List.of()));

		String first = service.start(config()).runId();
		String second = service.start(config()).runId();

		DayResult a = await(service, first).days().getFirst();
		DayResult b = await(service, second).days().getFirst();
		assertThat(a.status()).isEqualTo(DayStatus.DONE);
		assertThat(a.signals()).isEqualTo(b.signals()).isPositive();
		assertThat(a.reports()).isEqualTo(b.reports());
	}

	@Test
	void cancellingStopsTheRun() throws Exception {
		Scenario low = Scenarios.byId("low-sweep").orElseThrow();
		CountDownLatch inFetch = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		FakeBacktestAdapter slow = provider(new LinkedHashMap<>(Map.of(MON, low, TUE, low, WED, low)), List.of())
			.beforeEachPage(() -> {
				inFetch.countDown();
				try {
					release.await(30, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
			});
		BacktestRunService service = service(slow);

		String runId = service.start(config()).runId();
		assertThat(inFetch.await(10, TimeUnit.SECONDS)).isTrue();
		assertThat(service.cancel(runId)).isTrue();
		release.countDown();

		BacktestRun run = await(service, runId);
		assertThat(run.status()).isEqualTo(RunStatus.CANCELLED);
		assertThat(run.days()).extracting(DayResult::status).doesNotContain(DayStatus.RUNNING);
		assertThat(service.cancel(runId)).isFalse();
	}

	@Test
	void invalidRequestsAreRejectedBeforeAnythingStarts() {
		BacktestRunService service = service(new FakeBacktestAdapter(Map.of()));

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(new BacktestConfig(SYMBOLS, List.of("NOPE"))))
			.withMessageContaining("Unknown rule");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(new BacktestConfig(List.of("ES"), List.of("SEQUENCE_RANGE_SWEEP"))))
			.withMessageContaining("at least");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(new BacktestConfig(List.of("es!", "NQ"), List.of("SEQUENCE_RANGE_SWEEP"))))
			.withMessageContaining("Invalid symbol");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(new BacktestConfig(SYMBOLS, List.of())))
			.withMessageContaining("rule");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(new BacktestConfig(List.of(), List.of("SEQUENCE_RANGE_SWEEP"))))
			.withMessageContaining("symbol");
		assertThat(service.runs()).isEmpty();
	}

	@Test
	void withoutAHistoryProviderNoRunStarts() {
		BacktestAdapter none = new BacktestAdapter() {
			@Override
			public boolean available() {
				return false;
			}

			@Override
			public Map<String, String> start(java.util.Collection<String> symbols) {
				throw new AssertionError();
			}

			@Override
			public Page page(String symbol, String token) {
				throw new AssertionError();
			}
		};
		BacktestRunService service = service(none);

		assertThatExceptionOfType(IllegalStateException.class).isThrownBy(() -> service.start(config()));
	}
}
