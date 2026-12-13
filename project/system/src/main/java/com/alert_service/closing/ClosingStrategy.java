package com.alert_service.closing;

import java.util.Optional;

import com.alert_service.marketdata.OhlcvBar;

/** Decides when a followed alert ends. Stateless: the book owns the open alerts. Framework-free. */
public interface ClosingStrategy {

	/** Checks the next bar of the alert's instrument; empty while the alert stays open. */
	Optional<ClosingOutcome> onBar(OpenAlert alert, OhlcvBar bar);

	/** The day's bars ran out while the alert was open. */
	default ClosingOutcome onDataEnd(OpenAlert alert) {
		TrackedSetup setup = alert.setup();
		return new ClosingOutcome(setup, ClosingOutcome.Kind.DATA_ENDED, null, null, alert.lastPrice(),
				setup.referenceTime());
	}
}
