package com.alert_service.closing;

import java.math.BigDecimal;
import java.util.Map;

import org.springframework.stereotype.Component;

@Component
public class RangeLevelStrategyFactory implements ClosingStrategyFactory {

	public static final String TYPE = "RANGE_LEVELS";

	@Override
	public String type() {
		return TYPE;
	}

	@Override
	public String description() {
		return "Follows each alert until a bar passes a level (its range edge, or points from the reference price; params brokenPoints, reachedPoints), or its window ends";
	}

	@Override
	public ClosingStrategy create(Map<String, Object> params) {
		return new RangeLevelStrategy(points(params, "brokenPoints"), points(params, "reachedPoints"));
	}

	private static BigDecimal points(Map<String, Object> params, String name) {
		Object value = params.get(name);
		if (value == null || value.toString().isBlank()) {
			return null;
		}
		try {
			BigDecimal points = new BigDecimal(value.toString());
			if (points.signum() <= 0) {
				throw new IllegalArgumentException(name + " must be above 0");
			}
			return points;
		}
		catch (NumberFormatException ex) {
			throw new IllegalArgumentException(name + " must be a number");
		}
	}
}
