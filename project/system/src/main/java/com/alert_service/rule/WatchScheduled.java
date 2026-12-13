package com.alert_service.rule;

/** A rule factory whose rules can follow a {@link WatchSchedule}; the backtest rebuilds it for a run's schedule. */
public interface WatchScheduled<F> {

	F withSchedule(WatchSchedule schedule);
}
