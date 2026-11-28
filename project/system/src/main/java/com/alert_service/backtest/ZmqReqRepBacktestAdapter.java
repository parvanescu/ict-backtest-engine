package com.alert_service.backtest;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.zeromq.SocketType;
import org.zeromq.ZContext;
import org.zeromq.ZMQ;

import com.alert_service.marketdata.OhlcvBar;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Talks to the history provider over ZeroMQ REQ/REP. Two kinds of request, both JSON, one reply each:
 * <ul>
 * <li>{@code {"op":"start","symbols":["ES","NQ"]}} is answered with {@code {"pages":{"ES":"token",...}}}, the first
 * page token of each symbol the provider has data for.</li>
 * <li>{@code {"op":"page","symbol":"ES","page":"token","chunk":0}} is answered with
 * {@code {"chunk":0,"chunks":1,"bars":[...],"next":"token"|null}}. A page too large for one reply is split by the
 * provider into {@code chunks} replies; the service asks for chunks 0 to {@code chunks - 1} and joins them.
 * {@code chunks} may be left out for a single reply, and {@code next} is read from the last chunk.</li>
 * </ul>
 * Any reply may be {@code {"error":"text"}}. A request without a reply in time is repeated on a fresh socket (a REQ
 * socket cannot be reused after a missed reply), then fails: asking again is safe because a token always gives the
 * same page. Full contract: {@code documents/implementation_strategy/06_market_data_contract.md}.
 */
public class ZmqReqRepBacktestAdapter implements BacktestAdapter, AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(ZmqReqRepBacktestAdapter.class);
	private static final int MAX_CHUNKS = 100_000;

	private final BacktestProperties properties;
	private final JsonMapper mapper;
	private final ZContext context = new ZContext();

	public ZmqReqRepBacktestAdapter(BacktestProperties properties, JsonMapper mapper) {
		this.properties = properties;
		this.mapper = mapper;
	}

	@Override
	public boolean available() {
		return !properties.endpoint().isBlank();
	}

	@Override
	public Map<String, String> start(Collection<String> symbols) {
		Reply reply = exchange(new StartRequest("start", List.copyOf(symbols)), "start");
		if (reply.pages() == null) {
			throw new BacktestDataException("The start reply has no \"pages\"");
		}
		reply.pages().forEach((symbol, token) -> {
			if (!symbols.contains(symbol) || token == null || token.isBlank()) {
				throw new BacktestDataException("Unexpected start page for " + symbol + ": " + token);
			}
		});
		return Map.copyOf(reply.pages());
	}

	@Override
	public Page page(String symbol, String token) {
		List<OhlcvBar> bars = new ArrayList<>();
		int chunks = 1;
		String next = null;
		for (int chunk = 0; chunk < chunks; chunk++) {
			Reply reply = exchange(new PageRequest("page", symbol, token, chunk), symbol + " page " + token);
			if (reply.chunk() != null && reply.chunk() != chunk) {
				throw new BacktestDataException("Asked for chunk " + chunk + " of " + symbol + " page " + token
						+ ", got " + reply.chunk());
			}
			if (reply.bars() == null) {
				throw new BacktestDataException("The reply for " + symbol + " page " + token + " has no \"bars\"");
			}
			chunks = reply.chunks() == null ? 1 : reply.chunks();
			if (chunks < 1 || chunks > MAX_CHUNKS) {
				throw new BacktestDataException("Implausible chunk count " + chunks + " for " + symbol + " page " + token);
			}
			reply.bars().forEach(bar -> bars.add(toBar(bar, symbol)));
			next = reply.next() == null || reply.next().isBlank() ? null : reply.next();
		}
		return new Page(bars, next);
	}

	/** One request, with the retries. */
	private Reply exchange(Object request, String what) {
		byte[] payload = mapper.writeValueAsBytes(request);
		int attempts = properties.retries() + 1;
		for (int attempt = 1; attempt <= attempts; attempt++) {
			ZMQ.Socket socket = context.createSocket(SocketType.REQ);
			try {
				socket.setLinger(0);
				socket.setReceiveTimeOut((int) properties.requestTimeout().toMillis());
				socket.connect(properties.endpoint());
				socket.send(payload, 0);
				byte[] reply = socket.recv();
				if (reply != null) {
					return parse(reply, what);
				}
				log.warn("No reply for {} (attempt {} of {})", what, attempt, attempts);
			}
			finally {
				socket.close();
			}
		}
		throw new BacktestDataException("No reply for " + what + " from " + properties.endpoint() + " after "
				+ attempts + " attempts");
	}

	private Reply parse(byte[] bytes, String what) {
		Reply reply;
		try {
			reply = mapper.readValue(new String(bytes, StandardCharsets.UTF_8), Reply.class);
		}
		catch (JacksonException ex) {
			throw new BacktestDataException("Malformed reply for " + what + ": " + ex.getOriginalMessage(), ex);
		}
		if (reply.error() != null) {
			throw new BacktestDataException("History provider, " + what + ": " + reply.error());
		}
		return reply;
	}

	private static OhlcvBar toBar(Bar bar, String symbol) {
		if (bar.startTime() == null || bar.open() == null || bar.high() == null || bar.low() == null
				|| bar.close() == null || bar.volume() == null) {
			throw new BacktestDataException("Bar of " + symbol + " is missing a required field");
		}
		if (bar.symbol() != null && !bar.symbol().equals(symbol)) {
			throw new BacktestDataException("Bar of " + bar.symbol() + " in the pages of " + symbol);
		}
		try {
			return new OhlcvBar(symbol, bar.startTime(), bar.open(), bar.high(), bar.low(), bar.close(), bar.volume());
		}
		catch (IllegalArgumentException ex) {
			throw new BacktestDataException("Invalid bar of " + symbol + ": " + ex.getMessage(), ex);
		}
	}

	@Override
	public void close() {
		context.close();
	}

	record StartRequest(String op, List<String> symbols) {
	}

	record PageRequest(String op, String symbol, String page, int chunk) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	@JsonIgnoreProperties(ignoreUnknown = true)
	record Reply(String error, Map<String, String> pages, Integer chunk, Integer chunks, List<Bar> bars, String next) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Bar(String symbol, Long startTime, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
			Long volume) {
	}
}
