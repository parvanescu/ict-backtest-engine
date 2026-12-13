package com.alert_service.backtest;

import java.util.List;
import java.util.Map;

/**
 * What a user asks to backtest: the rules to run, the instruments they run on and, optionally, how their alerts are
 * followed after they fire. There is no time range: the history provider decides which days exist, and the run
 * processes what it sends.
 *
 * @param closing how fired alerts are followed; null to leave them as they are
 * @param windows weekday name to the quarters a range watch uses that day, one or several of {@code 1-2}, {@code 2-3},
 *                {@code 3-4}; a missing day uses {@code 3-4}, an empty list skips the day
 */
public record BacktestConfig(List<String> symbols, List<String> rules, Closing closing, Map<String, List<String>> windows) {

	/** A closing strategy by type, with its parameters. */
	public record Closing(String type, Map<String, Object> params) {

		public Closing {
			params = params == null ? Map.of() : Map.copyOf(params);
		}
	}

	public BacktestConfig {
		windows = windows == null ? Map.of() : Map.copyOf(windows);
	}

	public BacktestConfig(List<String> symbols, List<String> rules, Closing closing) {
		this(symbols, rules, closing, null);
	}

	public BacktestConfig(List<String> symbols, List<String> rules) {
		this(symbols, rules, null, null);
	}
}
