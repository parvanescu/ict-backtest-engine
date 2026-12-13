package com.alert_service.closing;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.alert_service.closing.ClosingOutcome.Kind;
import com.alert_service.closing.TrackedSetup.Side;
import com.alert_service.marketdata.OhlcvBar;

class OpenAlertBookTest {

	private static final Instant T0 = Instant.parse("2026-10-12T14:12:40Z");
	private static final Instant END = Instant.parse("2026-10-12T14:52:30Z");

	private static BigDecimal d(String v) {
		return new BigDecimal(v);
	}

	private static OhlcvBar bar(String symbol, Instant time, String low, String high, String close) {
		long nanos = time.getEpochSecond() * 1_000_000_000L;
		return new OhlcvBar(symbol, nanos, d(close), d(high), d(low), d(close), 1);
	}

	private static TrackedSetup setup(Side side) {
		return new TrackedSetup("RULE", "RULE[ES]", "ES", side, d("5100"), T0,
				Map.of(TrackedSetup.LOW_LEVEL, d("5090"), TrackedSetup.HIGH_LEVEL, d("5120")), END);
	}

	private static OpenAlertBook book() {
		return new OpenAlertBook(new RangeLevelStrategy());
	}

	@Test
	void aLowSideAlertIsBrokenBelowLAndReachedAboveH() {
		OpenAlertBook broken = book();
		broken.add(setup(Side.LOW));
		assertThat(broken.onBar(bar("ES", T0.plusSeconds(1), "5095", "5105", "5100"))).isEmpty();
		List<ClosingOutcome> out = broken.onBar(bar("ES", T0.plusSeconds(2), "5089.50", "5100", "5095"));
		assertThat(out).singleElement().satisfies(o -> {
			assertThat(o.kind()).isEqualTo(Kind.LEVEL_BROKEN);
			assertThat(o.level()).isEqualTo("L");
			assertThat(o.price()).isEqualByComparingTo("5089.50");
		});

		OpenAlertBook reached = book();
		reached.add(setup(Side.LOW));
		assertThat(reached.onBar(bar("ES", T0.plusSeconds(1), "5100", "5120.25", "5110")))
			.singleElement()
			.satisfies(o -> assertThat(o.kind()).isEqualTo(Kind.LEVEL_REACHED));
	}

	@Test
	void aHighSideAlertMirrors() {
		OpenAlertBook book = book();
		book.add(setup(Side.HIGH));
		assertThat(book.onBar(bar("ES", T0.plusSeconds(1), "5100", "5121", "5110"))).singleElement()
			.satisfies(o -> assertThat(o.kind()).isEqualTo(Kind.LEVEL_BROKEN));
		book = book();
		book.add(setup(Side.HIGH));
		assertThat(book.onBar(bar("ES", T0.plusSeconds(2), "5089", "5100", "5095"))).singleElement()
			.satisfies(o -> assertThat(o.kind()).isEqualTo(Kind.LEVEL_REACHED));
	}

	@Test
	void theWindowEndsOnTheFirstBarAtOrAfterTheEndTimeWithTheLastPrice() {
		OpenAlertBook book = book();
		book.add(setup(Side.LOW));
		book.onBar(bar("ES", T0.plusSeconds(1), "5099", "5101", "5100.5"));
		List<ClosingOutcome> out = book.onBar(bar("ES", END, "5099", "5101", "5100"));
		assertThat(out).singleElement().satisfies(o -> {
			assertThat(o.kind()).isEqualTo(Kind.WINDOW_ENDED);
			assertThat(o.price()).isEqualByComparingTo("5100.5");
		});
		assertThat(book.onBar(bar("ES", END.plusSeconds(1), "5000", "5200", "5100"))).isEmpty();
	}

	@Test
	void otherInstrumentsAreIgnoredAndDrainEndsWhatIsLeft() {
		OpenAlertBook book = book();
		book.add(setup(Side.LOW));
		assertThat(book.onBar(bar("NQ", T0.plusSeconds(1), "1", "99999", "5"))).isEmpty();
		assertThat(book.drain()).singleElement().satisfies(o -> assertThat(o.kind()).isEqualTo(Kind.DATA_ENDED));
		assertThat(book.drain()).isEmpty();
	}

	@Test
	void barsSeenBeforeTheSetupArrivedAreReplayed() {
		OpenAlertBook book = book();
		book.onBar(bar("ES", T0.plusSeconds(1), "5080", "5100", "5090"));
		assertThat(book.add(setup(Side.LOW))).singleElement()
			.satisfies(o -> assertThat(o.kind()).isEqualTo(Kind.LEVEL_BROKEN));
		assertThat(book.drain()).isEmpty();
	}

	@Test
	void anotherStrategyPlugsInWithoutChangingTheBook() {
		ClosingStrategy firstBar = (alert, bar) -> Optional
			.of(new ClosingOutcome(alert.setup(), Kind.WINDOW_ENDED, null, null, bar.close(), bar.startInstant()));
		OpenAlertBook book = new OpenAlertBook(firstBar);
		book.add(setup(Side.LOW));
		assertThat(book.onBar(bar("ES", T0.plusSeconds(1), "5099", "5101", "5100"))).hasSize(1);
	}

	@Test
	void levelsCanBePointsFromTheReferencePrice() {
		ClosingStrategy points = new RangeLevelStrategyFactory()
			.create(Map.of("brokenPoints", 5, "reachedPoints", "8"));
		OpenAlertBook book = new OpenAlertBook(points);
		book.add(setup(Side.LOW));
		assertThat(book.onBar(bar("ES", T0.plusSeconds(1), "5095.50", "5107", "5100"))).isEmpty();
		assertThat(book.onBar(bar("ES", T0.plusSeconds(2), "5094.75", "5100", "5098"))).singleElement()
			.satisfies(o -> {
				assertThat(o.kind()).isEqualTo(Kind.LEVEL_BROKEN);
				assertThat(o.level()).isEqualTo("BROKEN_POINTS");
				assertThat(o.levelPrice()).isEqualByComparingTo("5095");
			});
		assertThat(org.assertj.core.api.Assertions.catchThrowable(
				() -> new RangeLevelStrategyFactory().create(Map.of("brokenPoints", "-1"))))
			.isInstanceOf(IllegalArgumentException.class);
	}
}
