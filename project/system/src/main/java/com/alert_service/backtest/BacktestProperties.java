package com.alert_service.backtest;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * @param endpoint       ZeroMQ REP endpoint of the history provider (env {@code ALERT_BACKTEST_ENDPOINT}); empty
 *                       disables backtests
 * @param requestTimeout how long to wait for one reply before asking again
 * @param retries        extra attempts per request after a timeout
 * @param maxRuns        runs kept in memory; the oldest finished run goes first
 */
@ConfigurationProperties("alert.backtest")
public record BacktestProperties(@DefaultValue("") String endpoint,
		@DefaultValue("30s") Duration requestTimeout, @DefaultValue("2") int retries,
		@DefaultValue("10") int maxRuns) {
}
