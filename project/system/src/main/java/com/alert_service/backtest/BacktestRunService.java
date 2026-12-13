package com.alert_service.backtest;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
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
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.alert_service.closing.ClosingStrategyFactory;
import com.alert_service.closing.OpenAlertBook;
import com.alert_service.marketdata.MarketDataDecoder;
import com.alert_service.rule.AggregateRuleFactory;
import com.alert_service.rule.BasicRuleFactory;
import com.alert_service.rule.RuleKey;
import com.alert_service.rule.RuleResult;
import com.alert_service.rule.WatchSchedule;
import com.alert_service.rule.WatchScheduled;
import com.alert_service.signal.Signal;
import com.alert_service.timegrid.TimeGrid;

/**
 * Runs backtests. A run asks the {@link BacktestAdapter} for what the provider has and processes it day by day, one
 * trading day at a time, on its own thread: {@link DayAligner} releases a day when every instrument delivered its
 * bars of it, the bars go through the same rule code as live, and one {@link DayResult} plus the day's signals are
 * recorded. The next day is fetched while the current one is processed and never further ahead.
 * <p>
 * The run has no time range and no day list: days appear as the provider sends them, dated from the bars. A day
 * whose rules fail is marked FAILED and the run goes on; a page that cannot be fetched ends the run (FAILED), since
 * without that page the chain of its instrument has no next token.
 */
@Service
public class BacktestRunService implements AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(BacktestRunService.class);

	/** A rule type a user can pick. */
	public record RuleInfo(String type, int minSymbols) {
	}

	/** A closing strategy a user can pick. */
	public record ClosingInfo(String type, String description) {
	}

	private final List<BasicRuleFactory> basicRules;
	private final List<AggregateRuleFactory> aggregateRules;
	private final List<MarketDataDecoder<?>> decoders;
	private final Map<String, ClosingStrategyFactory> closing;
	private final BacktestAdapter adapter;
	private final BacktestResultStore store;
	private final BacktestPublisher publisher;
	private final TimeGrid grid;
	private final Map<String, Run> active = new ConcurrentHashMap<>();
	private final ExecutorService fetches = Executors.newVirtualThreadPerTaskExecutor();

	public BacktestRunService(List<BasicRuleFactory> basicRules, List<AggregateRuleFactory> aggregateRules,
			List<MarketDataDecoder<?>> decoders, List<ClosingStrategyFactory> closing, BacktestAdapter adapter, BacktestResultStore store,
			BacktestPublisher publisher, TimeGrid grid) {
		this.basicRules = basicRules;
		this.aggregateRules = aggregateRules;
		this.decoders = decoders;
		this.closing = closing.stream().collect(Collectors.toUnmodifiableMap(ClosingStrategyFactory::type, f -> f));
		this.adapter = adapter;
		this.store = store;
		this.publisher = publisher;
		this.grid = grid;
	}

	public boolean available() {
		return adapter.available();
	}

	/** The rule types that can be backtested. */
	public List<RuleInfo> rules() {
		return aggregateRules.stream()
			.map(f -> new RuleInfo(f.descriptor().type(), f.descriptor().minSymbols()))
			.sorted(Comparator.comparing(RuleInfo::type))
			.toList();
	}

	/** The closing strategies that can be picked. */
	public List<ClosingInfo> closingStrategies() {
		return closing.values().stream()
			.map(f -> new ClosingInfo(f.type(), f.description()))
			.sorted(Comparator.comparing(ClosingInfo::type))
			.toList();
	}

	/**
	 * Validates the request, creates the run and starts it in the background.
	 *
	 * @return the run, with no days yet
	 * @throws IllegalArgumentException for an invalid request
	 * @throws IllegalStateException    if no history provider is configured
	 */
	public BacktestRun start(BacktestConfig config) {
		if (!adapter.available()) {
			throw new IllegalStateException("No history provider configured (alert.backtest.endpoint)");
		}
		Run run = prepare(config);
		store.create(run.initial);
		active.put(run.id, run);
		Thread.ofVirtual().name("backtest-" + run.id).start(() -> execute(run));
		return run.initial;
	}

	private Run prepare(BacktestConfig config) {
		if (config == null || config.symbols() == null || config.symbols().isEmpty()) {
			throw new IllegalArgumentException("At least one symbol is required");
		}
		if (config.rules() == null || config.rules().isEmpty()) {
			throw new IllegalArgumentException("At least one rule is required");
		}
		List<String> symbols = List.copyOf(new LinkedHashSet<>(config.symbols()));
		List<String> rules = List.copyOf(new LinkedHashSet<>(config.rules()));

		WatchSchedule schedule = WatchSchedule.of(config.windows());
		BacktestContext context = new BacktestContext(scheduled(basicRules, schedule), scheduled(aggregateRules, schedule), decoders);
		Run run = new Run(UUID.randomUUID().toString(), new BacktestConfig(symbols, rules, config.closing(), config.windows()), context);
		try {
			if (config.closing() != null) {
				ClosingStrategyFactory factory = closing.get(config.closing().type());
				if (factory == null) {
					throw new IllegalArgumentException(
							"Unknown closing strategy " + config.closing().type() + ", known: " + closing.keySet());
				}
				context.follow(new OpenAlertBook(factory.create(config.closing().params())), run::onResult);
			}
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

	/** The factories that follow a schedule, rebuilt for it; the others as they are. */
	@SuppressWarnings("unchecked")
	private static <F> List<F> scheduled(List<F> factories, WatchSchedule schedule) {
		return factories.stream()
			.map(f -> f instanceof WatchScheduled<?> aware ? (F) aware.withSchedule(schedule) : f)
			.toList();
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
			DayAligner aligner = new DayAligner(adapter, grid, run.initial.config().symbols(), fetches);
			CompletableFuture<Optional<DayBatch>> next = fetchNext(aligner);
			while (true) {
				if (run.cancelled.get()) {
					next.cancel(true);
					status = RunStatus.CANCELLED;
					break;
				}
				Optional<DayBatch> batch = next.get();
				if (batch.isEmpty()) {
					break;
				}
				next = fetchNext(aligner);
				processDay(run, batch.get());
				if (run.cancelled.get()) {
					status = RunStatus.CANCELLED;
				}
			}
		}
		catch (ExecutionException ex) {
			Throwable cause = ex.getCause() == null ? ex : ex.getCause();
			log.warn("Backtest {} stopped: {}", run.id, cause.getMessage());
			status = RunStatus.FAILED;
			error = cause.getMessage();
		}
		catch (CancellationException | InterruptedException ex) {
			if (ex instanceof InterruptedException) {
				Thread.currentThread().interrupt();
			}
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

	private CompletableFuture<Optional<DayBatch>> fetchNext(DayAligner aligner) {
		return CompletableFuture.supplyAsync(aligner::next, fetches);
	}

	private void processDay(Run run, DayBatch batch) {
		LocalDate day = batch.day();
		Map<String, Integer> bars = new LinkedHashMap<>();
		batch.bars().entrySet().stream().sorted(Map.Entry.comparingByKey())
			.forEach(e -> bars.put(e.getKey(), e.getValue().size()));
		List<String> missing = batch.missing();
		emit(new BacktestEvent(run.id, null, null, DayResult.running(day, bars, missing)));

		run.startDay();
		long started = System.nanoTime();
		try {
			run.context.feed(batch, run.cancelled::get);
		}
		catch (RuntimeException ex) {
			log.warn("Backtest {} day {} failed: {}", run.id, day, ex.getMessage());
			record(run, DayResult.failed(day, bars, missing, ex.getMessage()), run.daySignals);
			return;
		}
		run.context.endDay();
		long millis = Duration.ofNanos(System.nanoTime() - started).toMillis();
		DayStatus status = run.cancelled.get() ? DayStatus.CANCELLED : DayStatus.DONE;
		record(run, new DayResult(day, status, bars, run.daySignals.size(), run.dayReports,
				Map.copyOf(run.dayByRule), run.dayFirst, millis, missing, null), run.daySignals);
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
			this.initial = new BacktestRun(id, config, RunStatus.RUNNING, Instant.now(), null, null, List.of());
		}

		private void startDay() {
			daySignals = new ArrayList<>();
			dayByRule = new LinkedHashMap<>();
			dayReports = 0;
			dayFirst = null;
		}

		private void onResult(RuleResult result) {
			context.track(result);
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
