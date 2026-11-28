package com.alert_service.backtest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.zeromq.SocketType;
import org.zeromq.ZContext;
import org.zeromq.ZMQ;

import com.alert_service.demo.HistoryServer;
import com.alert_service.marketdata.OhlcvBar;

import tools.jackson.databind.json.JsonMapper;

/** The real ZeroMQ REQ/REP path: against the demo provider and against hand-made replies. */
class ZmqReqRepBacktestAdapterTest {

	private static final LocalDate MON = LocalDate.of(2026, 10, 12);
	private static final List<String> SYMBOLS = List.of("ES", "NQ", "YM", "RTY");

	private static ZmqReqRepBacktestAdapter adapter(String endpoint) {
		return new ZmqReqRepBacktestAdapter(new BacktestProperties(endpoint, Duration.ofMillis(500), 1, 10),
				JsonMapper.builder().build());
	}

	private static HistoryServer server(LocalDate from, LocalDate to, int chunkBars) {
		return new HistoryServer("tcp://127.0.0.1:*", new HistoryServer.Config(from, to, "rotate"), chunkBars);
	}

	/** Follows the chain of one symbol to its end. */
	private static List<List<OhlcvBar>> chain(ZmqReqRepBacktestAdapter adapter, String symbol, String first) {
		List<List<OhlcvBar>> pages = new ArrayList<>();
		for (String token = first; token != null;) {
			BacktestAdapter.Page page = adapter.page(symbol, token);
			pages.add(page.bars());
			token = page.next();
		}
		return pages;
	}

	@Test
	void followsTheTokensOfEverySymbolAndReassemblesChunks() throws Exception {
		// 5,400 bars a day at 1,000 per reply: 6 chunks per page, the last one partial.
		try (HistoryServer server = server(MON, MON.plusDays(8), 1_000);
				ZmqReqRepBacktestAdapter adapter = adapter(server.endpoint())) {
			var first = adapter.start(SYMBOLS);

			assertThat(first).containsOnlyKeys(SYMBOLS).containsValue("ES@" + MON);
			SYMBOLS.forEach(symbol -> {
				List<List<OhlcvBar>> pages = chain(adapter, symbol, first.get(symbol));
				assertThat(pages).hasSize(7); // Mon-Fri and the next Mon-Tue: the span ends on a Tuesday
				assertThat(pages).allSatisfy(page -> {
					assertThat(page).hasSize(5_400);
					assertThat(page).extracting(OhlcvBar::symbol).containsOnly(symbol);
					assertThat(page).extracting(OhlcvBar::startTime).isSorted().doesNotHaveDuplicates();
				});
			});
		}
	}

	@Test
	void aSymbolTheProviderDoesNotKnowHasNoFirstPage() throws Exception {
		try (HistoryServer server = server(MON, MON, 3_600); ZmqReqRepBacktestAdapter adapter = adapter(server.endpoint())) {
			assertThat(adapter.start(List.of("ES", "CL"))).containsOnlyKeys("ES");
		}
	}

	@Test
	void aSpanWithoutWeekdaysHasNoPagesAtAll() throws Exception {
		LocalDate saturday = LocalDate.of(2026, 10, 17);
		try (HistoryServer server = server(saturday, saturday.plusDays(1), 3_600);
				ZmqReqRepBacktestAdapter adapter = adapter(server.endpoint())) {
			assertThat(adapter.start(SYMBOLS)).isEmpty();
		}
	}

	@Test
	void aSilentProviderFailsAfterTheRetries() throws Exception {
		try (ZContext context = new ZContext(); ZmqReqRepBacktestAdapter lost = adapterFor(context, request -> null)) {
			assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> lost.start(SYMBOLS))
				.withMessageContaining("No reply")
				.withMessageContaining("2 attempts");
		}
	}

	@Test
	void anErrorReplyAndMalformedRepliesFailWithTheReason() throws Exception {
		try (ZContext context = new ZContext();
				ZmqReqRepBacktestAdapter broken = adapterFor(context, request -> "{\"error\":\"quota exceeded\"}")) {
			assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> broken.start(SYMBOLS))
				.withMessageContaining("quota exceeded");
		}
		try (ZContext context = new ZContext(); ZmqReqRepBacktestAdapter garbage = adapterFor(context, request -> "not json")) {
			assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> garbage.start(SYMBOLS))
				.withMessageContaining("Malformed");
		}
		try (ZContext context = new ZContext();
				ZmqReqRepBacktestAdapter noBars = adapterFor(context, request -> "{\"next\":null}")) {
			assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> noBars.page("ES", "t"))
				.withMessageContaining("no \"bars\"");
		}
	}

	@Test
	void aSingleReplyMayLeaveOutTheChunkFields() throws Exception {
		String reply = "{\"bars\":[{\"startTime\":1760277600000000000,\"open\":1,\"high\":2,\"low\":0.5,\"close\":1.5,\"volume\":3}],"
				+ "\"next\":\"t2\"}";
		try (ZContext context = new ZContext(); ZmqReqRepBacktestAdapter simple = adapterFor(context, request -> reply)) {
			BacktestAdapter.Page page = simple.page("ES", "t1");

			assertThat(page.next()).isEqualTo("t2");
			assertThat(page.bars()).singleElement().satisfies(bar -> {
				assertThat(bar.symbol()).isEqualTo("ES");
				assertThat(bar.high()).isEqualByComparingTo("2");
			});
		}
	}

	@Test
	void aBarOfAnotherSymbolOrAnInvalidBarIsRejected() throws Exception {
		String other = "{\"bars\":[{\"symbol\":\"NQ\",\"startTime\":1,\"open\":1,\"high\":2,\"low\":1,\"close\":1,\"volume\":1}]}";
		String inverted = "{\"bars\":[{\"startTime\":1,\"open\":1,\"high\":1,\"low\":2,\"close\":1,\"volume\":1}]}";
		try (ZContext context = new ZContext(); ZmqReqRepBacktestAdapter a = adapterFor(context, request -> other)) {
			assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> a.page("ES", "t"))
				.withMessageContaining("NQ in the pages of ES");
		}
		try (ZContext context = new ZContext(); ZmqReqRepBacktestAdapter b = adapterFor(context, request -> inverted)) {
			assertThatExceptionOfType(BacktestDataException.class).isThrownBy(() -> b.page("ES", "t"))
				.withMessageContaining("Invalid bar");
		}
	}

	@Test
	void availableOnlyWithAnEndpoint() {
		try (ZmqReqRepBacktestAdapter none = adapter("")) {
			assertThat(none.available()).isFalse();
		}
		try (ZmqReqRepBacktestAdapter some = adapter("tcp://127.0.0.1:5558")) {
			assertThat(some.available()).isTrue();
		}
	}

	/** A REP socket answering every request with {@code answer(request)}, or not at all if that is null. */
	private static ZmqReqRepBacktestAdapter adapterFor(ZContext context, Function<String, String> answer) {
		ZMQ.Socket rep = context.createSocket(SocketType.REP);
		rep.setReceiveTimeOut(100);
		rep.bind("tcp://127.0.0.1:*");
		String endpoint = rep.getLastEndpoint();
		Thread.ofPlatform().daemon().start(() -> {
			try {
				while (!Thread.currentThread().isInterrupted()) {
					byte[] request = rep.recv();
					if (request == null) {
						continue;
					}
					String reply = answer.apply(new String(request, StandardCharsets.UTF_8));
					if (reply != null) {
						rep.send(reply.getBytes(StandardCharsets.UTF_8), 0);
					}
				}
			}
			catch (RuntimeException closed) {
				// the context was closed by the test
			}
		});
		return adapter(endpoint);
	}
}
