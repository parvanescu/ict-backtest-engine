package com.alert_service.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.zeromq.SocketType;
import org.zeromq.ZContext;
import org.zeromq.ZMQ;

import com.alert_service.demo.HistoryServer;
import com.alert_service.demo.Scenarios;
import com.alert_service.marketdata.OhlcvBar;

import tools.jackson.databind.json.JsonMapper;

/** The real ZeroMQ REQ/REP path against the demo history server. */
class ZmqReqRepBacktestAdapterTest {

	private static final LocalDate DAY = LocalDate.of(2026, 10, 12);

	private HistoryServer server;
	private ZmqReqRepBacktestAdapter adapter;

	@BeforeEach
	void start() throws Exception {
		server = new HistoryServer("tcp://127.0.0.1:*", Scenarios.byId("low-sweep").orElseThrow());
		adapter = adapter(server.endpoint(), 1_000);
	}

	@AfterEach
	void stop() throws Exception {
		adapter.close();
		server.close();
	}

	private static ZmqReqRepBacktestAdapter adapter(String endpoint, int chunkSize) {
		return new ZmqReqRepBacktestAdapter(
				new BacktestProperties(endpoint, Duration.ofMillis(500), 1, chunkSize, 366, 10),
				JsonMapper.builder().build());
	}

	@Test
	void reassemblesTheChunksOfAWholeDayPerSymbol() {
		// 5,400 bars per symbol at 1,000 per reply: 6 chunks, the last one partial.
		DayBatch batch = adapter.fetchDay(DAY, List.of("ES", "NQ", "YM", "RTY"));

		assertThat(batch.bars()).containsOnlyKeys("ES", "NQ", "YM", "RTY");
		batch.bars().forEach((symbol, bars) -> {
			assertThat(bars).hasSize(5_400);
			assertThat(bars).extracting(OhlcvBar::symbol).containsOnly(symbol);
			assertThat(bars).extracting(OhlcvBar::startTime).isSorted().doesNotHaveDuplicates();
		});
	}

	@Test
	void aDayWithoutDataIsEmptyListsNotAnError() {
		DayBatch batch = adapter.fetchDay(DAY.plusDays(1), List.of("ES", "NQ"));

		assertThat(batch.isEmpty()).isTrue();
		assertThat(batch.bars()).containsOnlyKeys("ES", "NQ");
	}

	@Test
	void anUnknownSymbolHasNoBars() {
		assertThat(adapter.fetchDay(DAY, List.of("CL")).bars().get("CL")).isEmpty();
	}

	@Test
	void aSilentServiceFailsTheDayAfterTheRetries() throws Exception {
		try (ZContext context = new ZContext()) {
			ZMQ.Socket silent = context.createSocket(SocketType.REP);
			silent.bind("tcp://127.0.0.1:*");
			try (ZmqReqRepBacktestAdapter lost = adapter(silent.getLastEndpoint(), 1_000)) {
				assertThatExceptionOfType(BacktestDataException.class)
					.isThrownBy(() -> lost.fetchDay(DAY, List.of("ES")))
					.withMessageContaining("No reply")
					.withMessageContaining("2 attempts");
			}
		}
	}

	@Test
	void availableOnlyWithAnEndpoint() {
		assertThat(adapter.available()).isTrue();
		try (ZmqReqRepBacktestAdapter none = adapter("", 1_000)) {
			assertThat(none.available()).isFalse();
		}
	}
}
