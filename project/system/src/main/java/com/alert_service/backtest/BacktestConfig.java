package com.alert_service.backtest;

import java.util.List;

/**
 * What a user asks to backtest: the rules to run and the instruments they run on. There is no time range: the
 * history provider decides which days exist, and the run processes what it sends.
 */
public record BacktestConfig(List<String> symbols, List<String> rules) {
}
