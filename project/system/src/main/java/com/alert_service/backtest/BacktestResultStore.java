package com.alert_service.backtest;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import com.alert_service.signal.Signal;

/** Where runs and their alerts are kept. In memory for now; a database can implement this later. */
public interface BacktestResultStore {

	void create(BacktestRun run);

	Optional<BacktestRun> find(String runId);

	List<BacktestRun> list();

	void updateDay(String runId, DayResult day, List<Signal> signals);

	void finish(String runId, RunStatus status, String error);

	Optional<List<Signal>> signals(String runId, LocalDate day);
}
