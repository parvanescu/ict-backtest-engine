package com.alert_service.backtest;

import java.util.List;
import java.util.Map;

/**
 * What a user asks to backtest: the rules to run, the instruments they run on and, optionally, how their alerts are
 * followed after they fire. There is no time range: the history provider decides which days exist, and the run
 * processes what it sends.
 *
 * @param closing how fired alerts are followed; null to leave them as they are
 */
public record BacktestConfig(List<String> symbols, List<String> rules, Closing closing) {

	/** A closing strategy by type, with its parameters. */
	public record Closing(String type, Map<String, Object> params) {

		public Closing {
			params = params == null ? Map.of() : Map.copyOf(params);
		}
	}

	public BacktestConfig(List<String> symbols, List<String> rules) {
		this(symbols, rules, null);
	}
}
