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
 * A stand-in history provider for trying the backtest, and the reference implementation of the provider side of the
 * contract in {@code documents/implementation_strategy/06_market_data_contract.md} (how to write a real one:
 * {@code 07_history_provider_guide.md}). It binds a ZeroMQ REP socket and answers two requests:
 * <ul>
 * <li>{@code start}: the token of the first page of every symbol it has data for.</li>
 * <li>{@code page}: one trading day of one symbol (the bars of {@link ScenarioPlayer}'s window, split into chunks of
 * {@code chunkBars} bars) and the token of the next day, or null after the last one.</li>
 * </ul>
 * The provider alone decides which days exist: the {@link Config} (set at start and changeable on the simulator
 * page) names the first and last date and the scenario. Weekends and dates outside the span have no data. A token is
 * {@code SYMBOL@DATE}; the server keeps no per-client state, so any token can be asked for again. A day is generated
 * when asked for (a 6-month span is never held in memory) from its scenario and a seed taken from its date, so a day
 * always looks the same.
 */
public final class HistoryServer implements AutoCloseable {

	public static final String ROTATE = "rotate";
	private static final int DEFAULT_CHUNK_BARS = 3600;
	/** Generated days kept for the several requests (4 symbols, several chunks) that fetch one day. */
	private static final int CACHED_DAYS = 3;

	/**
	 * What the provider has.
	 *
	 * @param scenario a scenario id for every day, or {@link #ROTATE} for the four scenarios to take turns by date
	 */
	public record Config(LocalDate from, LocalDate to, String scenario) {

		public Config {
			if (from == null || to == null) {
				throw new IllegalArgumentException("from and to are required");
			}
			if (to.isBefore(from)) {
				throw new IllegalArgumentException("to is before from");
			}
			if (scenario == null || (!scenario.equals(ROTATE) && Scenarios.byId(scenario).isEmpty())) {
				throw new IllegalArgumentException("Unknown scenario " + scenario + ", use " + ROTATE + " or one of "
						+ Scenarios.ALL.stream().map(Scenario::id).toList());
			}
		}

		/** The weekdays between {@code from} and {@code to}. */
		public long openDays() {
			return from.datesUntil(to.plusDays(1)).filter(HistoryServer::isWeekday).count();
		}
	}

	private final int chunkBars;
	private final Map<LocalDate, Map<String, List<OhlcvBar>>> days = new LinkedHashMap<>();
	private final JsonMapper mapper = JsonMapper.builder().build();
	private final ZContext context = new ZContext();
	private final ZMQ.Socket socket;
	private final Thread thread;
	private final String endpoint;
	private volatile Config config;
	private volatile boolean running = true;

	public HistoryServer(String endpoint, Config config) {
		this(endpoint, config, DEFAULT_CHUNK_BARS);
	}

	/**
	 * @param endpoint  a ZeroMQ endpoint to bind, e.g. {@code tcp://*:5558}; a trailing {@code :*} picks a free port
	 * @param chunkBars bars per reply; a page with more bars is sent in several chunks
	 */
	public HistoryServer(String endpoint, Config config, int chunkBars) {
		this.config = config;
		this.chunkBars = chunkBars;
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

	public Config config() {
		return config;
	}

	/** Changes what the provider has. Pages already handed out stay valid if their day is still in the span. */
	public synchronized void configure(Config newConfig) {
		this.config = newConfig;
		days.clear();
	}

	static boolean isWeekday(LocalDate day) {
		return day.getDayOfWeek() != DayOfWeek.SATURDAY && day.getDayOfWeek() != DayOfWeek.SUNDAY;
	}

	/** The scenario played on {@code day}. */
	Scenario scenarioOn(LocalDate day) {
		Config current = config;
		return current.scenario().equals(ROTATE)
				? Scenarios.ALL.get((int) Math.floorMod(day.toEpochDay(), Scenarios.ALL.size()))
				: Scenarios.byId(current.scenario()).orElseThrow();
	}

	private boolean hasData(LocalDate day) {
		Config current = config;
		return !day.isBefore(current.from()) && !day.isAfter(current.to()) && isWeekday(day);
	}

	/** The first day with data on or after {@code day}, or null. */
	private LocalDate firstOpenDay(LocalDate day) {
		Config current = config;
		for (LocalDate d = day; !d.isAfter(current.to()); d = d.plusDays(1)) {
			if (hasData(d)) {
				return d;
			}
		}
		return null;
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
				reply = error("Bad request: " + ex.getMessage());
			}
			socket.send(reply.getBytes(StandardCharsets.UTF_8), 0);
		}
	}

	private String error(String message) {
		return mapper.writeValueAsString(Map.of("error", message));
	}

	private String reply(JsonNode request) throws InterruptedException {
		String op = request.path("op").asString("");
		return switch (op) {
			case "start" -> start(request);
			case "page" -> page(request);
			default -> error("Unknown op '" + op + "', expected start or page");
		};
	}

	private String start(JsonNode request) {
		LocalDate first = firstOpenDay(config.from());
		Map<String, String> pages = new LinkedHashMap<>();
		for (JsonNode symbol : request.path("symbols")) {
			if (first != null && ScenarioPlayer.SYMBOLS.contains(symbol.asString(""))) {
				pages.put(symbol.asString(), token(symbol.asString(), first));
			}
		}
		return mapper.writeValueAsString(Map.of("pages", pages));
	}

	private String page(JsonNode request) throws InterruptedException {
		String token = request.path("page").asString("");
		int at = token.indexOf('@');
		if (at < 1) {
			return error("Unknown page token '" + token + "'");
		}
		String symbol = token.substring(0, at);
		LocalDate day = LocalDate.parse(token.substring(at + 1));
		int chunk = request.path("chunk").asInt(0);
		List<OhlcvBar> all = hasData(day) ? generate(day).getOrDefault(symbol, List.of()) : List.of();
		int chunks = Math.max(1, (all.size() + chunkBars - 1) / chunkBars);
		List<OhlcvBar> slice = all.subList(Math.min(chunk * chunkBars, all.size()),
				Math.min((chunk + 1) * chunkBars, all.size()));
		LocalDate nextDay = firstOpenDay(day.plusDays(1));
		StringBuilder json = new StringBuilder("{\"chunk\":%d,\"chunks\":%d,\"next\":%s,\"bars\":["
			.formatted(chunk, chunks, nextDay == null ? "null" : "\"" + token(symbol, nextDay) + "\""));
		for (int i = 0; i < slice.size(); i++) {
			OhlcvBar bar = slice.get(i);
			json.append(i == 0 ? "" : ",")
				.append("{\"startTime\":%d,\"open\":%s,\"high\":%s,\"low\":%s,\"close\":%s,\"volume\":%d}"
					.formatted(bar.startTime(), bar.open().toPlainString(), bar.high().toPlainString(),
							bar.low().toPlainString(), bar.close().toPlainString(), bar.volume()));
		}
		return json.append("]}").toString();
	}

	private static String token(String symbol, LocalDate day) {
		return symbol + "@" + day;
	}

	private synchronized Map<String, List<OhlcvBar>> generate(LocalDate day) throws InterruptedException {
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

	@Override
	public void close() throws InterruptedException {
		running = false;
		thread.join(2_000);
		context.close();
	}
}
