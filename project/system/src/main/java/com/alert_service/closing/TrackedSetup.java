package com.alert_service.closing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;

/**
 * What a rule hands over so that its alert can be followed after it fired: where it was seen, named price levels and
 * the time after which it is no longer followed. Rule-agnostic: a strategy decides what the levels mean.
 *
 * @param rule           rule type that raised the alert
 * @param ruleKey        key of that rule instance
 * @param symbol         the instrument the alert is about; later bars of it are checked
 * @param side           the side of the alert ({@code LOW} or {@code HIGH})
 * @param referencePrice the price the alert was seen at
 * @param referenceTime  bar time (UTC) of that price
 * @param levels         named prices, keys {@link #LOW_LEVEL} and {@link #HIGH_LEVEL} for a range
 * @param endTime        bar time (UTC) from which the alert is no longer followed
 */
public record TrackedSetup(String rule, String ruleKey, String symbol, Side side, BigDecimal referencePrice,
		Instant referenceTime, Map<String, BigDecimal> levels, Instant endTime) {

	public static final String LOW_LEVEL = "L";
	public static final String HIGH_LEVEL = "H";

	public enum Side {
		LOW, HIGH
	}

	public TrackedSetup {
		Objects.requireNonNull(symbol, "symbol");
		Objects.requireNonNull(side, "side");
		Objects.requireNonNull(referencePrice, "referencePrice");
		Objects.requireNonNull(referenceTime, "referenceTime");
		Objects.requireNonNull(endTime, "endTime");
		levels = Map.copyOf(levels);
	}
}
