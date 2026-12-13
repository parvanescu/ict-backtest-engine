package com.alert_service.closing;

import java.util.Map;

/** Builds a strategy from request parameters. Implementations are the only Spring components of this package. */
public interface ClosingStrategyFactory {

	/** Name used in requests and listed in the catalog. */
	String type();

	/** One line describing the strategy for the settings dialog. */
	String description();

	/** @throws IllegalArgumentException for invalid parameters */
	ClosingStrategy create(Map<String, Object> params);
}
