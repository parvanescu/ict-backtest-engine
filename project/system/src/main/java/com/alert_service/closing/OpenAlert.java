package com.alert_service.closing;

import java.math.BigDecimal;

import com.alert_service.marketdata.OhlcvBar;

/** A followed setup and the last bar seen for it. */
public final class OpenAlert {

	private final TrackedSetup setup;
	private OhlcvBar last;

	OpenAlert(TrackedSetup setup) {
		this.setup = setup;
	}

	public TrackedSetup setup() {
		return setup;
	}

	/** The close of the last bar checked, or the reference price before any. */
	public BigDecimal lastPrice() {
		return last == null ? setup.referencePrice() : last.close();
	}

	void seen(OhlcvBar bar) {
		this.last = bar;
	}
}
