package com.alert_service.backtest;

import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.alert_service.signal.Signal;

/** Keeps at most {@code maxRuns} runs; adding one over the limit drops the oldest finished run. */
public final class InMemoryBacktestResultStore implements BacktestResultStore {

	private final int maxRuns;
	private final Map<String, Entry> runs = new LinkedHashMap<>();

	public InMemoryBacktestResultStore(int maxRuns) {
		this.maxRuns = maxRuns;
	}

	@Override
	public synchronized void create(BacktestRun run) {
		if (runs.size() >= maxRuns) {
			runs.entrySet()
				.stream()
				.filter(e -> e.getValue().status != RunStatus.RUNNING)
				.map(Map.Entry::getKey)
				.findFirst()
				.ifPresent(runs::remove);
		}
		runs.put(run.runId(), new Entry(run));
	}

	@Override
	public synchronized Optional<BacktestRun> find(String runId) {
		return Optional.ofNullable(runs.get(runId)).map(Entry::snapshot);
	}

	@Override
	public synchronized List<BacktestRun> list() {
		return runs.values().stream().map(Entry::snapshot).toList();
	}

	@Override
	public synchronized void updateDay(String runId, DayResult day, List<Signal> signals) {
		Entry entry = runs.get(runId);
		if (entry != null) {
			entry.days.put(day.day(), day);
			entry.signals.put(day.day(), List.copyOf(signals));
		}
	}

	@Override
	public synchronized void finish(String runId, RunStatus status, String error) {
		Entry entry = runs.get(runId);
		if (entry != null) {
			entry.status = status;
			entry.error = error;
			entry.finishedAt = Instant.now();
		}
	}

	@Override
	public synchronized Optional<List<Signal>> signals(String runId, LocalDate day) {
		Entry entry = runs.get(runId);
		if (entry == null || !entry.days.containsKey(day)) {
			return Optional.empty();
		}
		return Optional.of(entry.signals.getOrDefault(day, List.of()));
	}

	private static final class Entry {

		private final BacktestRun initial;
		private final Map<LocalDate, DayResult> days = new LinkedHashMap<>();
		private final Map<LocalDate, List<Signal>> signals = new LinkedHashMap<>();
		private RunStatus status;
		private String error;
		private Instant finishedAt;

		private Entry(BacktestRun run) {
			this.initial = run;
			this.status = run.status();
			run.days().forEach(d -> days.put(d.day(), d));
		}

		private BacktestRun snapshot() {
			return new BacktestRun(initial.runId(), initial.config(), status, initial.startedAt(), finishedAt, error,
					new ArrayList<>(days.values()));
		}
	}
}
