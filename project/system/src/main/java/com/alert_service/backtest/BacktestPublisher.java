package com.alert_service.backtest;

/** Where run progress goes; the STOMP implementation lives in the api package. */
@FunctionalInterface
public interface BacktestPublisher {

	void publish(BacktestEvent event);
}
