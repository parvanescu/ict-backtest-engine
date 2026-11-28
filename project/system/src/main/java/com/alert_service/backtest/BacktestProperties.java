package com.alert_service.backtest;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param endpoint       ZeroMQ REP endpoint of the history service (env {@code ALERT_BACKTEST_ENDPOINT}); empty
 *                       disables backtests
 * @param requestTimeout how long to wait for one reply before retrying
 * @param retries        extra attempts per request after a timeout
 * @param chunkSize      bars per reply; a full 24 h day is 86,400 bars per symbol, too big for one JSON frame
 * @param maxDays        longest accepted date range
 * @param maxRuns        runs kept in memory; the oldest finished run goes first
 */
@ConfigurationProperties("alert.backtest")
public record BacktestProperties(@DefaultValue("") String endpoint,
		@DefaultValue("30s") Duration requestTimeout, @DefaultValue("2") int retries,
		@DefaultValue("3600") int chunkSize, @DefaultValue("366") int maxDays, @DefaultValue("10") int maxRuns) {
}
