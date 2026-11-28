package com.alert_service.backtest;

import java.time.LocalDate;
import java.util.List;

/**
 * What a user asks to backtest: every chosen rule type runs on all the chosen symbols, over each trading day from
 * {@code from} to {@code to} inclusive.
 */
public record BacktestConfig(LocalDate from, LocalDate to, List<String> symbols, List<String> rules) {
}
