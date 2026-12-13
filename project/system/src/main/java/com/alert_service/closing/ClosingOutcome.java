package com.alert_service.closing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.alert_service.rule.RuleResult;

/**
 * How a followed alert ended. {@code level} and {@code levelPrice} are set for the two level outcomes only.
 */
public record ClosingOutcome(TrackedSetup setup, Kind kind, String level, BigDecimal levelPrice, BigDecimal price,
		Instant time) {

	public enum Kind {
		/** Price went past the edge the alert's side was drawn from. */
		LEVEL_BROKEN,
		/** Price went past the opposite edge. */
		LEVEL_REACHED,
		/** The end time passed with neither. */
		WINDOW_ENDED,
		/** The day's bars ran out before the end time. */
		DATA_ENDED
	}

	/** A report of facts, scoped to the alert's instrument. */
	public RuleResult toResult() {
		Map<String, Object> evidence = new LinkedHashMap<>();
		evidence.put("side", setup.side().name());
		evidence.put("referencePrice", setup.referencePrice());
		evidence.put("referenceTime", setup.referenceTime().toString());
		evidence.put("price", price);
		if (level != null) {
			evidence.put("level", level);
			evidence.put("levelPrice", levelPrice);
		}
		evidence.put("endTime", setup.endTime().toString());
		return new RuleResult(RuleResult.Kind.REPORT, setup.rule(), setup.ruleKey(), kind.name(), null,
				List.of(setup.symbol()), time, evidence, null);
	}
}
