package com.alert_service.backtest;

/** Historical data could not be fetched or failed validation. */
public class BacktestDataException extends RuntimeException {

	public BacktestDataException(String message) {
		super(message);
	}

	public BacktestDataException(String message, Throwable cause) {
		super(message, cause);
	}
}
