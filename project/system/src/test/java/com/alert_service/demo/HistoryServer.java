package com.alert_service.demo;

import java.nio.charset.StandardCharsets;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.zeromq.SocketType;
import org.zeromq.ZContext;
import org.zeromq.ZMQ;

import com.alert_service.marketdata.OhlcvBar;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * A stand-in history service for trying the backtest: answers the REQ/REP requests of
 * {@code 06_market_data_contract} with generated {@link Scenarios scenario} days.
 * <p>
 * It serves every weekday from {@code from} to {@code to}; weekends and days outside the span have no data, like a
 * closed market. A day is generated when first asked for (a 6-month span is never held in memory) from the scenario
 * and a seed taken from its date, so a day always looks the same. With a fixed scenario every day plays it; without,
 * the four scenarios take turns by date, so a long run shows days with events and days without.
 */
public final class HistoryServer implements AutoCloseable {

	/** Generated days kept for the several requests (4 symbols, several chunks) that fetch one day. */
	private static final int CACHED_DAYS = 3;

	private final LocalDate from;
	private final LocalDate to;
	private final Scenario fixed;
	private final Map<LocalDate, Map<String, List<OhlcvBar>>> days = new LinkedHashMap<>();
	private final JsonMapper mapper = JsonMapper.builder().build();
	private final ZContext context = new ZContext();
	private final ZMQ.Socket socket;
	private final Thread thread;
	private final String endpoint;
	private volatile boolean running = true;

	/** Serves only the scenarios' own day, 2026-10-12, with {@code scenario}. */
	public HistoryServer(String endpoint, Scenario scenario) {
		this(endpoint, ScenarioPlayer.DAY, ScenarioPlayer.DAY, scenario);
	}

	/**
	 * @param endpoint a ZeroMQ endpoint to bind, e.g. {@code tcp://*:5558}; a trailing {@code :*} picks a free port
	 * @param fixed    the scenario every day plays, or null for the scenarios to take turns
	 */
	public HistoryServer(String endpoint, LocalDate from, LocalDate to, Scenario fixed) {
		if (to.isBefore(from)) {
			throw new IllegalArgumentException("to is before from");
		}
		this.from = from;
		this.to = to;
		this.fixed = fixed;
		socket = context.createSocket(SocketType.REP);
		socket.setReceiveTimeOut(200);
		socket.bind(endpoint);
		this.endpoint = socket.getLastEndpoint();
		thread = Thread.ofPlatform().name("history-server").daemon().start(this::serve);
	}

	/** The bound endpoint, with the real port. */
	public String endpoint() {
		return endpoint;
	}

	/** The scenario played on {@code day}. */
	Scenario scenarioOn(LocalDate day) {
		return fixed != null ? fixed : Scenarios.ALL.get((int) Math.floorMod(day.toEpochDay(), Scenarios.ALL.size()));
	}

	boolean hasData(LocalDate day) {
		return !day.isBefore(from) && !day.isAfter(to) && day.getDayOfWeek() != DayOfWeek.SATURDAY
				&& day.getDayOfWeek() != DayOfWeek.SUNDAY;
	}

	private void serve() {
		while (running) {
			byte[] request = socket.recv();
			if (request == null) {
				continue;
			}
			String reply;
			try {
				reply = reply(mapper.readTree(new String(request, StandardCharsets.UTF_8)));
			}
			catch (RuntimeException | InterruptedException ex) {
				if (ex instanceof InterruptedException) {
					Thread.currentThread().interrupt();
				}
				reply = "{\"error\":" + mapper.writeValueAsString("Bad request: " + ex.getMessage()) + "}";
			}
			socket.send(reply.getBytes(StandardCharsets.UTF_8), 0);
		}
	}

	private Map<String, List<OhlcvBar>> generate(LocalDate day) throws InterruptedException {
		Map<String, List<OhlcvBar>> bars = days.get(day);
		if (bars == null) {
			Map<String, List<OhlcvBar>> generated = new HashMap<>();
			ScenarioPlayer.play(scenarioOn(day), day, 42 + day.toEpochDay(),
					bar -> generated.computeIfAbsent(bar.symbol(), k -> new ArrayList<>()).add(bar));
			bars = generated;
			days.put(day, bars);
			while (days.size() > CACHED_DAYS) {
				days.remove(days.keySet().iterator().next());
			}
		}
		return bars;
	}

	private String reply(JsonNode request) throws InterruptedException {
		String dayText = request.get("day").asString();
		LocalDate day = LocalDate.parse(dayText);
		String symbol = request.get("symbol").asString();
		int chunk = request.get("chunk").asInt();
		int chunkSize = request.get("chunkSize").asInt();
		List<OhlcvBar> all = hasData(day) ? generate(day).getOrDefault(symbol, List.of()) : List.of();
		int chunks = (all.size() + chunkSize - 1) / chunkSize;
		List<OhlcvBar> slice = all.subList(Math.min(chunk * chunkSize, all.size()),
				Math.min((chunk + 1) * chunkSize, all.size()));
		StringBuilder json = new StringBuilder("{\"symbol\":\"%s\",\"day\":\"%s\",\"chunk\":%d,\"chunks\":%d,\"bars\":["
			.formatted(symbol, dayText, chunk, chunks));
		for (int i = 0; i < slice.size(); i++) {
			OhlcvBar bar = slice.get(i);
			json.append(i == 0 ? "" : ",")
				.append("{\"startTime\":%d,\"open\":%s,\"high\":%s,\"low\":%s,\"close\":%s,\"volume\":%d}"
					.formatted(bar.startTime(), bar.open().toPlainString(), bar.high().toPlainString(),
							bar.low().toPlainString(), bar.close().toPlainString(), bar.volume()));
		}
		return json.append("]}").toString();
	}

	@Override
	public void close() throws InterruptedException {
		running = false;
		thread.join(2_000);
		context.close();
	}
}
