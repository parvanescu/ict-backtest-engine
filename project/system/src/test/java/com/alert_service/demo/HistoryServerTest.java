package com.alert_service.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import com.alert_service.backtest.BacktestAdapter.Page;
import com.alert_service.backtest.BacktestProperties;
import com.alert_service.backtest.ZmqReqRepBacktestAdapter;
import com.alert_service.timegrid.TimeGrid;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class HistoryServerTest {

	private static final LocalDate MON = LocalDate.of(2026, 10, 12);
	private static final List<String> SYMBOLS = List.of("ES", "NQ", "YM", "RTY");

	private static HistoryServer.Config config(LocalDate from, LocalDate to, String scenario) {
		return new HistoryServer.Config(from, to, scenario);
	}

	private static ZmqReqRepBacktestAdapter adapterTo(HistoryServer server) {
		return new ZmqReqRepBacktestAdapter(
				new BacktestProperties(server.endpoint(), Duration.ofSeconds(5), 0, 10), JsonMapper.builder().build());
	}

	/** The trading days of the pages of one symbol, followed from its first token. */
	private static List<LocalDate> daysOf(ZmqReqRepBacktestAdapter adapter, String symbol) {
		List<LocalDate> days = new ArrayList<>();
		for (String token = adapter.start(List.of(symbol)).get(symbol); token != null;) {
			Page page = adapter.page(symbol, token);
			days.add(TimeGrid.cme().position(page.bars().getFirst().startInstant()).tradingDay());
			token = page.next();
		}
		return days;
	}

	@Test
	void servesOnlyWeekdaysOfTheConfiguredSpanOneDayPerPage() throws Exception {
		try (HistoryServer server = new HistoryServer("tcp://127.0.0.1:*", config(MON, MON.plusDays(13), "rotate"));
				ZmqReqRepBacktestAdapter adapter = adapterTo(server)) {
			assertThat(daysOf(adapter, "ES")).containsExactlyElementsOf(
					MON.datesUntil(MON.plusDays(14)).filter(HistoryServer::isWeekday).toList());
		}
	}

	@Test
	void everyDayLooksTheSameEachTimeAndDaysDiffer() throws Exception {
		try (HistoryServer server = new HistoryServer("tcp://127.0.0.1:*", config(MON, MON.plusDays(1), "rotate"));
				ZmqReqRepBacktestAdapter adapter = adapterTo(server)) {
			String first = adapter.start(List.of("ES")).get("ES");

			Page monday = adapter.page("ES", first);

			assertThat(adapter.page("ES", first).bars()).isEqualTo(monday.bars());
			assertThat(adapter.page("ES", monday.next()).bars()).isNotEqualTo(monday.bars());
			assertThat(monday.bars()).hasSize(5_400);
		}
	}

	@Test
	void theSpanCanBeChangedWhileRunningAndTheNextStartSeesIt() throws Exception {
		try (HistoryServer server = new HistoryServer("tcp://127.0.0.1:*", config(MON, MON, "rotate"));
				ZmqReqRepBacktestAdapter adapter = adapterTo(server)) {
			assertThat(daysOf(adapter, "ES")).hasSize(1);

			server.configure(config(MON, MON.plusDays(6), "low-sweep"));

			assertThat(daysOf(adapter, "ES")).hasSize(5);
			assertThat(adapter.start(SYMBOLS)).containsOnlyKeys(SYMBOLS);
		}
	}

	@Test
	void scenariosTakeTurnsByDateUnlessOneIsFixed() throws Exception {
		try (HistoryServer rotating = new HistoryServer("tcp://127.0.0.1:*", config(MON, MON.plusDays(30), "rotate"));
				HistoryServer fixed = new HistoryServer("tcp://127.0.0.1:*",
						config(MON, MON.plusDays(30), "no-event"))) {
			assertThat(IntStream.range(0, 4).mapToObj(i -> rotating.scenarioOn(MON.plusDays(i)).id()))
				.doesNotHaveDuplicates();
			assertThat(rotating.scenarioOn(MON).id()).isEqualTo(rotating.scenarioOn(MON.plusDays(4)).id());
			assertThat(fixed.scenarioOn(MON.plusDays(3)).id()).isEqualTo("no-event");
		}
	}

	@Test
	void anInvalidConfigIsRejected() {
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> config(MON, MON.minusDays(1), "rotate"))
			.withMessageContaining("before");
		assertThatExceptionOfType(IllegalArgumentException.class)
			.isThrownBy(() -> config(MON, MON, "nope"))
			.withMessageContaining("Unknown scenario");
	}

	@Test
	void theSimulatorPageCanReadAndChangeIt() throws Exception {
		SimulatorTest.FakeWire wire = new SimulatorTest.FakeWire();
		try (HistoryServer history = new HistoryServer("tcp://127.0.0.1:*", config(MON, MON.plusDays(6), "rotate"));
				Simulator simulator = new Simulator(wire);
				SimulatorServer server = new SimulatorServer(simulator, history, "127.0.0.1", 0)) {
			HttpClient http = HttpClient.newHttpClient();
			JsonMapper json = JsonMapper.builder().build();
			String base = "http://127.0.0.1:" + server.port() + "/api/history";

			JsonNode before = json.readTree(http.send(HttpRequest.newBuilder(URI.create(base)).build(),
					BodyHandlers.ofString()).body());
			assertThat(before.get("enabled").asBoolean()).isTrue();
			assertThat(before.get("from").asString()).isEqualTo("2026-10-12");
			assertThat(before.get("openDays").asInt()).isEqualTo(5);

			var changed = http.send(HttpRequest.newBuilder(URI.create(base))
				.header("Content-Type", "application/json")
				.POST(BodyPublishers.ofString("{\"from\":\"2026-11-02\",\"to\":\"2026-11-30\",\"scenario\":\"high-sweep\"}"))
				.build(), BodyHandlers.ofString());
			assertThat(changed.statusCode()).isEqualTo(200);
			assertThat(history.config()).isEqualTo(config(LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 30), "high-sweep"));
			assertThat(json.readTree(changed.body()).get("openDays").asInt()).isEqualTo(21);

			var invalid = http.send(HttpRequest.newBuilder(URI.create(base))
				.header("Content-Type", "application/json")
				.POST(BodyPublishers.ofString("{\"from\":\"2026-11-30\",\"to\":\"2026-11-02\",\"scenario\":\"rotate\"}"))
				.build(), BodyHandlers.ofString());
			assertThat(invalid.statusCode()).isEqualTo(400);
			assertThat(history.config().from()).isEqualTo(LocalDate.of(2026, 11, 2));
		}
	}

	@Test
	void withoutAProviderThePageSaysSoAndRefusesChanges() throws Exception {
		SimulatorTest.FakeWire wire = new SimulatorTest.FakeWire();
		try (Simulator simulator = new Simulator(wire); SimulatorServer server = new SimulatorServer(simulator, "127.0.0.1", 0)) {
			HttpClient http = HttpClient.newHttpClient();
			String base = "http://127.0.0.1:" + server.port() + "/api/history";

			var view = http.send(HttpRequest.newBuilder(URI.create(base)).build(), BodyHandlers.ofString());
			assertThat(view.body()).contains("\"enabled\":false");
			var post = http.send(HttpRequest.newBuilder(URI.create(base))
				.header("Content-Type", "application/json")
				.POST(BodyPublishers.ofString("{}"))
				.build(), BodyHandlers.ofString());
			assertThat(post.statusCode()).isEqualTo(409);
		}
	}
}
