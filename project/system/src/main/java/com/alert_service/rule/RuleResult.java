package com.alert_service.rule;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.alert_service.closing.TrackedSetup;
import com.alert_service.timegrid.GridLevel;

/**
 * What an aggregate rule emits. Whether it becomes a signal is decided outside the rule.
 *
 * @param kind      {@code REPORT} (a fact worth showing, e.g. a rule firing for an instrument) or {@code STATUS}
 * @param code      what the report or status is about, e.g. {@code RANGE_SWEEP_EVENT}, {@code EXTREMITY_PASSED},
 *                  {@code INVALID_WINDOW}
 * @param eventTime bar time (UTC) that produced it
 * @param evidence  the numbers behind it
 * @param setup     optional: lets the alert be followed after it fired (never part of a signal); null for most results
 */
public record RuleResult(Kind kind, String rule, String ruleKey, String code, GridLevel level, List<String> scope,
		Instant eventTime, Map<String, Object> evidence, TrackedSetup setup) {

	public enum Kind {
		REPORT, STATUS
	}

	public RuleResult {
		Objects.requireNonNull(kind, "kind");
		Objects.requireNonNull(eventTime, "eventTime");
		scope = List.copyOf(scope);
		evidence = Map.copyOf(evidence);
	}

	public RuleResult(Kind kind, String rule, String ruleKey, String code, GridLevel level, List<String> scope,
			Instant eventTime, Map<String, Object> evidence) {
		this(kind, rule, ruleKey, code, level, scope, eventTime, evidence, null);
	}

	/** The same result with one more evidence entry. */
	public RuleResult with(String name, Object value) {
		Map<String, Object> more = new java.util.LinkedHashMap<>(evidence);
		more.put(name, value);
		return new RuleResult(kind, rule, ruleKey, code, level, scope, eventTime, more, setup);
	}

	/** The same result with {@code setup} to follow. */
	public RuleResult following(TrackedSetup setup) {
		return new RuleResult(kind, rule, ruleKey, code, level, scope, eventTime, evidence, setup);
	}

	public static RuleResult report(RuleKey key, String code, GridLevel level, List<String> scope, Instant eventTime,
			Map<String, Object> evidence) {
		return new RuleResult(Kind.REPORT, key.type(), key.toString(), code, level, scope, eventTime, evidence);
	}

	public static RuleResult status(RuleKey key, String code, List<String> scope, Instant eventTime,
			Map<String, Object> evidence) {
		return new RuleResult(Kind.STATUS, key.type(), key.toString(), code, null, scope, eventTime, evidence);
	}
}
