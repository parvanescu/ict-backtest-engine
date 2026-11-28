package com.alert_service.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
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
import com.alert_service.marketdata.OhlcvBar;
import com.alert_service.marketdata.OhlcvJsonDecoder;
import com.alert_service.rule.aggregate.sequencerangesweep.SequenceRangeSweepFactory;
import com.alert_service.rule.basic.rangebreak.RangeBreakWatchFactory;
import com.alert_service.signal.Signal;
import com.alert_service.timegrid.TimeGrid;

import tools.jackson.databind.json.JsonMapper;

/** The backtest runs the same rules as live: replaying a scenario gives the events the live test expects. */
class BacktestRunServiceTest {

	private static final LocalDate SCENARIO_DAY = LocalDate.of(2026, 10, 12);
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
				adapter, new InMemoryBacktestResultStore(5), events::add,
				new BacktestProperties("tcp://unused", Duration.ofSeconds(1), 0, 3600, 31, 5));
		services.add(service);
		return service;
	}

	/** Serves the scenario on {@link #SCENARIO_DAY}, nothing on 10-11 and a failure on 10-13. */
	private static BacktestAdapter scenarioAdapter(Scenario scenario) {
		return (day, symbols) -> {
			if (day.equals(LocalDate.of(2026, 10, 13))) {
				throw new BacktestDataException("history service is down");
			}
			Map<String, List<OhlcvBar>> bars = new HashMap<>();
			symbols.forEach(s -> bars.put(s, new ArrayList<>()));
			if (day.equals(SCENARIO_DAY)) {
				try {
					ScenarioPlayer.play(scenario, bar -> bars.get(bar.symbol()).add(bar));
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
					throw new IllegalStateException(ex);
				}
			}
			return new DayBatch(day, bars);
		};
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

	private static BacktestConfig config(LocalDate from, LocalDate to) {
		return new BacktestConfig(from, to, SYMBOLS, List.of("SEQUENCE_RANGE_SWEEP"));
	}

	@ParameterizedTest
	@MethodSource("scenarios")
	void aReplayedDayProducesTheExpectedEventsAndFailedDaysDoNotStopTheRun(Scenario scenario) throws Exception {
		BacktestRunService service = service(scenarioAdapter(scenario));

		BacktestRun started = service.start(config(LocalDate.of(2026, 10, 11), LocalDate.of(2026, 10, 14)));
		assertThat(started.days()).extracting(DayResult::status).containsOnly(DayStatus.PENDING);
		BacktestRun run = await(service, started.runId());

		assertThat(run.status()).isEqualTo(RunStatus.DONE);
		assertThat(run.days()).extracting(DayResult::day, DayResult::status)
			.containsExactly(org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 10, 11), DayStatus.NO_DATA),
					org.assertj.core.groups.Tuple.tuple(SCENARIO_DAY, DayStatus.DONE),
					org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 10, 13), DayStatus.FAILED),
					org.assertj.core.groups.Tuple.tuple(LocalDate.of(2026, 10, 14), DayStatus.NO_DATA));
		DayResult failed = run.days().get(2);
		assertThat(failed.error()).contains("history service is down");

		DayResult day = run.days().get(1);
		assertThat(day.bars()).containsOnlyKeys(SYMBOLS).containsValue(5_400);
		assertThat(day.signals()).isPositive();
		assertThat(day.firstSignal()).isNotNull();
		assertThat(day.byRule()).containsOnlyKeys("SEQUENCE_RANGE_SWEEP[ES,NQ,RTY,YM]");

		List<Signal> signals = service.signals(run.runId(), SCENARIO_DAY).orElseThrow();
		assertThat(signals).hasSize(day.signals());
		assertThat(signals).extracting(Signal::id).doesNotHaveDuplicates();
		Set<String> found = new TreeSet<>();
		for (Signal signal : signals) {
			if ("RANGE_SWEEP_EVENT".equals(signal.code())) {
				found.add(signal.scope().getFirst() + "@"
						+ Instant.parse(signal.eventTime()).atZone(TimeGrid.NEW_YORK).toLocalTime());
			}
		}
		assertThat(found).containsExactlyInAnyOrderElementsOf(EXPECTED.get(scenario.id()));

		assertThat(service.signals(run.runId(), LocalDate.of(2026, 10, 13))).hasValue(List.of());
		assertThat(events).extracting(BacktestEvent::status).contains(RunStatus.DONE);
		assertThat(events.stream().filter(e -> e.day() != null && e.day().day().equals(SCENARIO_DAY))
			.map(e -> e.day().status())).containsExactly(DayStatus.RUNNING, DayStatus.DONE);
	}

	@Test
	void twoRunsDoNotShareRuleState() throws Exception {
		Scenario scenario = Scenarios.byId("low-sweep").orElseThrow();
		BacktestRunService service = service(scenarioAdapter(scenario));

		String first = service.start(config(SCENARIO_DAY, SCENARIO_DAY)).runId();
		String second = service.start(config(SCENARIO_DAY, SCENARIO_DAY)).runId();

		DayResult a = await(service, first).days().getFirst();
		DayResult b = await(service, second).days().getFirst();
		assertThat(a.status()).isEqualTo(DayStatus.DONE);
		assertThat(a.signals()).isEqualTo(b.signals()).isPositive();
		assertThat(a.reports()).isEqualTo(b.reports());
	}

	@Test
	void cancellingStopsTheRunAndSkipsTheRestOfTheDays() throws Exception {
		CountDownLatch inFetch = new CountDownLatch(1);
		CountDownLatch release = new CountDownLatch(1);
		BacktestAdapter slow = new BacktestAdapter() {
			@Override
			public DayBatch fetchDay(LocalDate day, Collection<String> symbols) {
				inFetch.countDown();
				try {
					release.await(30, TimeUnit.SECONDS);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				Map<String, List<OhlcvBar>> bars = new HashMap<>();
				symbols.forEach(s -> bars.put(s, List.of()));
				return new DayBatch(day, bars);
			}
		};
		BacktestRunService service = service(slow);

		String runId = service.start(config(SCENARIO_DAY, SCENARIO_DAY.plusDays(5))).runId();
		assertThat(inFetch.await(10, TimeUnit.SECONDS)).isTrue();
		assertThat(service.cancel(runId)).isTrue();
		release.countDown();

		BacktestRun run = await(service, runId);
		assertThat(run.status()).isEqualTo(RunStatus.CANCELLED);
		assertThat(run.days()).extracting(DayResult::status).doesNotContain(DayStatus.PENDING, DayStatus.RUNNING);
		assertThat(service.cancel(runId)).isFalse();
	}

	@Test
	void invalidRequestsAreRejectedBeforeAnythingStarts() {
		BacktestRunService service = service((day, symbols) -> new DayBatch(day, Map.of()));
		LocalDate d = SCENARIO_DAY;

		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(config(d.plusDays(1), d)))
			.withMessageContaining("before");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(config(d, d.plusDays(60))))
			.withMessageContaining("At most 31");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(new BacktestConfig(d, d, SYMBOLS, List.of("NOPE"))))
			.withMessageContaining("Unknown rule");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(new BacktestConfig(d, d, List.of("ES"), List.of("SEQUENCE_RANGE_SWEEP"))))
			.withMessageContaining("at least");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> service.start(new BacktestConfig(d, d, List.of("es!"), List.of("SEQUENCE_RANGE_SWEEP"))))
			.withMessageContaining("Invalid symbol");
		assertThat(service.runs()).isEmpty();
	}

	@Test
	void withoutAHistoryServiceNoRunStarts() {
		BacktestAdapter none = new BacktestAdapter() {
			@Override
			public boolean available() {
				return false;
			}

			@Override
			public DayBatch fetchDay(LocalDate day, Collection<String> symbols) {
				throw new AssertionError();
			}
		};
		BacktestRunService service = service(none);

		assertThatExceptionOfType(IllegalStateException.class)
			.isThrownBy(() -> service.start(config(SCENARIO_DAY, SCENARIO_DAY)));
	}
}
