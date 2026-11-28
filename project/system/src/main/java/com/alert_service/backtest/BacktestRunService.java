package com.alert_service.backtest;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.alert_service.marketdata.MarketDataDecoder;
import com.alert_service.rule.AggregateRuleFactory;
import com.alert_service.rule.BasicRuleFactory;
import com.alert_service.rule.RuleKey;
import com.alert_service.rule.RuleResult;
import com.alert_service.signal.Signal;

/**
 * Runs backtests. A run walks the requested days one after the other on its own thread: it fetches a day from the
 * {@link BacktestAdapter}, publishes the bars through the same rules code as live, and records one {@link DayResult}
 * plus the day's signals. The next day is fetched while the current one is processed, and never further ahead, so
 * memory holds two days at most and the history service is never ahead of the rules.
 * <p>
 * A day that fails (no data, bad data, a rule error) is marked FAILED and the run goes on with the next one.
 */
@Service
public class BacktestRunService implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(BacktestRunService.class);

	/** A rule type a user can pick. */
	public record RuleInfo(String type, int minSymbols) {
	}

	private final List<BasicRuleFactory> basicRules;
	private final List<AggregateRuleFactory> aggregateRules;
	private final List<MarketDataDecoder<?>> decoders;
	private final BacktestAdapter adapter;
	private final BacktestResultStore store;
	private final BacktestPublisher publisher;
	private final BacktestProperties properties;
	private final Map<String, Run> active = new ConcurrentHashMap<>();
	private final ExecutorService fetches = Executors.newVirtualThreadPerTaskExecutor();

	public BacktestRunService(List<BasicRuleFactory> basicRules, List<AggregateRuleFactory> aggregateRules,
			List<MarketDataDecoder<?>> decoders, BacktestAdapter adapter, BacktestResultStore store,
			BacktestPublisher publisher, BacktestProperties properties) {
		this.basicRules = basicRules;
		this.aggregateRules = aggregateRules;
		this.decoders = decoders;
		this.adapter = adapter;
		this.store = store;
		this.publisher = publisher;
		this.properties = properties;
	}

	public boolean available() {
		return adapter.available();
	}

	/** The rule types that can be backtested. */
	public List<RuleInfo> rules() {
		return aggregateRules.stream()
			.map(f -> new RuleInfo(f.descriptor().type(), f.descriptor().minSymbols()))
			.sorted(java.util.Comparator.comparing(RuleInfo::type))
			.toList();
	}

	/**
	 * Validates the request, creates the run and starts it in the background.
	 *
	 * @return the run with every day still PENDING
	 * @throws IllegalArgumentException for an invalid request
	 * @throws IllegalStateException    if no history service is configured
	 */
	public BacktestRun start(BacktestConfig config) {
		if (!adapter.available()) {
			throw new IllegalStateException("No history service configured (alert.backtest.endpoint)");
		}
		Run run = prepare(config);
		store.create(run.initial);
		active.put(run.id, run);
		Thread.ofVirtual().name("backtest-" + run.id).start(() -> execute(run));
		return run.initial;
	}

	private Run prepare(BacktestConfig config) {
		if (config == null || config.from() == null || config.to() == null) {
			throw new IllegalArgumentException("from and to are required");
		}
		if (config.to().isBefore(config.from())) {
			throw new IllegalArgumentException("to is before from");
		}
		long dayCount = config.from().datesUntil(config.to().plusDays(1)).count();
		if (dayCount > properties.maxDays()) {
			throw new IllegalArgumentException("At most " + properties.maxDays() + " days per run, got " + dayCount);
		}
		if (config.symbols() == null || config.symbols().isEmpty()) {
			throw new IllegalArgumentException("At least one symbol is required");
		}
		if (config.rules() == null || config.rules().isEmpty()) {
			throw new IllegalArgumentException("At least one rule is required");
		}
		List<String> symbols = List.copyOf(new LinkedHashSet<>(config.symbols()));
		List<String> rules = List.copyOf(new LinkedHashSet<>(config.rules()));

		BacktestContext context = new BacktestContext(basicRules, aggregateRules, decoders);
		Run run = new Run(UUID.randomUUID().toString(), new BacktestConfig(config.from(), config.to(), symbols, rules),
				context);
		try {
			for (String type : rules) {
				RuleKey key = context.registry().keyFor(type, symbols);
				context.attach(key, run::onResult);
			}
		}
		catch (RuntimeException ex) {
			context.close();
			throw ex;
		}
		return run;
	}

	/** Asks a running run to stop after the current bars; returns false if it is not running. */
	public boolean cancel(String runId) {
		Run run = active.get(runId);
		if (run == null) {
			return false;
		}
		run.cancelled.set(true);
		return true;
	}

	public Optional<BacktestRun> run(String runId) {
		return store.find(runId);
	}

	public List<BacktestRun> runs() {
		return store.list();
	}

	public Optional<List<Signal>> signals(String runId, LocalDate day) {
		return store.signals(runId, day);
	}

	private void execute(Run run) {
		RunStatus status = RunStatus.DONE;
		String error = null;
		try (BacktestContext context = run.context) {
			List<LocalDate> days = run.initial.days().stream().map(DayResult::day).toList();
			CompletableFuture<DayBatch> next = fetch(days.get(0), run);
			for (int i = 0; i < days.size(); i++) {
				LocalDate day = days.get(i);
				CompletableFuture<DayBatch> current = next;
				if (run.cancelled.get()) {
					current.cancel(true);
					status = RunStatus.CANCELLED;
					skipRemaining(run, days.subList(i, days.size()));
					break;
				}
				DayBatch batch;
				try {
					batch = current.get();
				}
				catch (ExecutionException ex) {
					Throwable cause = ex.getCause() == null ? ex : ex.getCause();
					log.warn("Backtest {} day {} failed to load: {}", run.id, day, cause.getMessage());
					record(run, DayResult.failed(day, cause.getMessage()), List.of());
					next = i + 1 < days.size() ? fetch(days.get(i + 1), run) : null;
					continue;
				}
				catch (CancellationException ex) {
					status = RunStatus.CANCELLED;
					skipRemaining(run, days.subList(i, days.size()));
					break;
				}
				next = i + 1 < days.size() ? fetch(days.get(i + 1), run) : null;
				processDay(run, batch);
			}
			if (run.cancelled.get() && status == RunStatus.DONE) {
				status = RunStatus.CANCELLED;
			}
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			status = RunStatus.CANCELLED;
		}
		catch (RuntimeException ex) {
			log.error("Backtest {} failed", run.id, ex);
			status = RunStatus.FAILED;
			error = ex.getMessage();
		}
		finally {
			active.remove(run.id);
			store.finish(run.id, status, error);
			emit(new BacktestEvent(run.id, status, error, null));
		}
	}

	private CompletableFuture<DayBatch> fetch(LocalDate day, Run run) {
		return CompletableFuture.supplyAsync(() -> adapter.fetchDay(day, run.initial.config().symbols()), fetches);
	}

	private void processDay(Run run, DayBatch batch) {
		LocalDate day = batch.day();
		if (batch.isEmpty()) {
			record(run, new DayResult(day, DayStatus.NO_DATA, Map.of(), 0, 0, Map.of(), null, 0, null), List.of());
			return;
		}
		Map<String, Integer> bars = new LinkedHashMap<>();
		batch.bars().entrySet().stream().sorted(Map.Entry.comparingByKey())
			.forEach(e -> bars.put(e.getKey(), e.getValue().size()));
		emit(new BacktestEvent(run.id, null, null, new DayResult(day, DayStatus.RUNNING, bars, 0, 0, Map.of(), null, 0, null)));

		run.startDay();
		long started = System.nanoTime();
		try {
			run.context.feed(batch, run.cancelled::get);
		}
		catch (RuntimeException ex) {
			log.warn("Backtest {} day {} failed: {}", run.id, day, ex.getMessage());
			record(run, DayResult.failed(day, ex.getMessage()), run.daySignals);
			return;
		}
		long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();
		DayStatus status = run.cancelled.get() ? DayStatus.SKIPPED : DayStatus.DONE;
		record(run, new DayResult(day, status, bars, run.daySignals.size(), run.dayReports,
				Map.copyOf(run.dayByRule), run.dayFirst, millis, null), run.daySignals);
	}

	private void skipRemaining(Run run, List<LocalDate> days) {
		days.forEach(d -> record(run, DayResult.pending(d).withStatus(DayStatus.SKIPPED), List.of()));
	}

	private void record(Run run, DayResult day, List<Signal> signals) {
		store.updateDay(run.id, day, signals);
		emit(new BacktestEvent(run.id, null, null, day));
	}

	private void emit(BacktestEvent event) {
		try {
			publisher.publish(event);
		}
		catch (RuntimeException ex) {
			log.warn("Could not publish backtest event {}", event, ex);
		}
	}

	@Override
	public void close() {
		active.values().forEach(run -> run.cancelled.set(true));
		fetches.shutdownNow();
	}

	/** One run. The signal fields are only touched by the run thread, which is the one the rules run on. */
	private static final class Run {

		private final String id;
		private final BacktestContext context;
		private final BacktestRun initial;
		private final AtomicBoolean cancelled = new AtomicBoolean();
		private long nextSignalId = 1;
		private List<Signal> daySignals = new ArrayList<>();
		private Map<String, Integer> dayByRule = new LinkedHashMap<>();
		private int dayReports;
		private String dayFirst;

		private Run(String id, BacktestConfig config, BacktestContext context) {
			this.id = id;
			this.context = context;
			List<DayResult> days = config.from().datesUntil(config.to().plusDays(1)).map(DayResult::pending).toList();
			this.initial = new BacktestRun(id, config, RunStatus.RUNNING, Instant.now(), null, null, days);
		}

		private void startDay() {
			daySignals = new ArrayList<>();
			dayByRule = new LinkedHashMap<>();
			dayReports = 0;
			dayFirst = null;
		}

		private void onResult(RuleResult result) {
			Signal signal = Signal.of(nextSignalId++, result);
			daySignals.add(signal);
			dayByRule.merge(signal.ruleKey(), 1, Integer::sum);
			if (RuleResult.Kind.REPORT.name().equals(signal.kind())) {
				dayReports++;
			}
			if (dayFirst == null) {
				dayFirst = signal.eventTime();
			}
		}
	}
}
