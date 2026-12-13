package com.alert_service.closing;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

import com.alert_service.closing.ClosingOutcome.Kind;
import com.alert_service.closing.TrackedSetup.Side;
import com.alert_service.marketdata.OhlcvBar;

/**
 * Ends an alert when a bar goes past one of the setup's range edges, or when the end time passes. For a {@code LOW}
 * side the edge it was drawn from is {@code L} and the opposite one {@code H}; {@code HIGH} mirrors. A bar past both
 * edges counts as broken.
 * <p>
 * A level can instead be given as points from the setup's reference price: {@code brokenPoints} replaces the edge
 * the side was drawn from, {@code reachedPoints} the opposite one. Null keeps the range edge.
 */
public final class RangeLevelStrategy implements ClosingStrategy {

	public static final String BROKEN_POINTS = "BROKEN_POINTS";
	public static final String REACHED_POINTS = "REACHED_POINTS";

	private final BigDecimal brokenPoints;
	private final BigDecimal reachedPoints;

	public RangeLevelStrategy() {
		this(null, null);
	}

	public RangeLevelStrategy(BigDecimal brokenPoints, BigDecimal reachedPoints) {
		this.brokenPoints = brokenPoints;
		this.reachedPoints = reachedPoints;
	}

	@Override
	public Optional<ClosingOutcome> onBar(OpenAlert alert, OhlcvBar bar) {
		TrackedSetup setup = alert.setup();
		Instant time = bar.startInstant();
		if (!time.isBefore(setup.endTime())) {
			return Optional.of(new ClosingOutcome(setup, Kind.WINDOW_ENDED, null, null, alert.lastPrice(), time));
		}
		boolean low = setup.side() == Side.LOW;
		String own = low ? TrackedSetup.LOW_LEVEL : TrackedSetup.HIGH_LEVEL;
		String opposite = low ? TrackedSetup.HIGH_LEVEL : TrackedSetup.LOW_LEVEL;
		BigDecimal ownPrice = brokenPoints == null ? setup.levels().get(own)
				: setup.referencePrice().add(low ? brokenPoints.negate() : brokenPoints);
		BigDecimal oppositePrice = reachedPoints == null ? setup.levels().get(opposite)
				: setup.referencePrice().add(low ? reachedPoints : reachedPoints.negate());
		String ownName = brokenPoints == null ? own : BROKEN_POINTS;
		String oppositeName = reachedPoints == null ? opposite : REACHED_POINTS;
		if (low ? bar.low().compareTo(ownPrice) < 0 : bar.high().compareTo(ownPrice) > 0) {
			return Optional.of(new ClosingOutcome(setup, Kind.LEVEL_BROKEN, ownName, ownPrice,
					low ? bar.low() : bar.high(), time));
		}
		if (low ? bar.high().compareTo(oppositePrice) > 0 : bar.low().compareTo(oppositePrice) < 0) {
			return Optional.of(new ClosingOutcome(setup, Kind.LEVEL_REACHED, oppositeName, oppositePrice,
					low ? bar.high() : bar.low(), time));
		}
		return Optional.empty();
	}
}
