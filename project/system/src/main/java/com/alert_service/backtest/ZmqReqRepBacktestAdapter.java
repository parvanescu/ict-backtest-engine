package com.alert_service.backtest;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.zeromq.SocketType;
import org.zeromq.ZContext;
import org.zeromq.ZMQ;

import com.alert_service.marketdata.OhlcvBar;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Pulls a day from the history service over ZeroMQ REQ/REP: one request per symbol and chunk, because a full day
 * of 1-second bars (86,400 per symbol) is too large for one JSON frame. The symbols of a day are fetched in
 * parallel, each on its own socket; a request that times out is retried on a fresh socket (the REQ socket cannot
 * be reused after a missed reply).
 * <p>
 * Request: {@code {"day":"2026-10-12","symbol":"ES","chunk":0,"chunkSize":3600}}.
 * Reply: {@code {"symbol":"ES","day":"2026-10-12","chunk":0,"chunks":24,"bars":[BarEvent...]}} or
 * {@code {"error":"..."}}. {@code chunks} is the total for that symbol and day (0 when there is no data).
 * Contract details: {@code documents/implementation_strategy/06_market_data_contract.md}.
 */
public class ZmqReqRepBacktestAdapter implements BacktestAdapter, AutoCloseable {

	private static final Logger log = LoggerFactory.getLogger(ZmqReqRepBacktestAdapter.class);
	private static final int MAX_CHUNKS = 100_000;

	private final BacktestProperties properties;
	private final JsonMapper mapper;
	private final ZContext context = new ZContext();
	private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

	public ZmqReqRepBacktestAdapter(BacktestProperties properties, JsonMapper mapper) {
		this.properties = properties;
		this.mapper = mapper;
	}

	@Override
	public boolean available() {
		return !properties.endpoint().isBlank();
	}

	@Override
	public DayBatch fetchDay(LocalDate day, Collection<String> symbols) {
		Map<String, CompletableFuture<List<OhlcvBar>>> pending = new LinkedHashMap<>();
		for (String symbol : symbols) {
			pending.put(symbol, CompletableFuture.supplyAsync(() -> fetchSymbol(day, symbol), executor));
		}
		Map<String, List<OhlcvBar>> bars = new LinkedHashMap<>();
		try {
			pending.forEach((symbol, future) -> bars.put(symbol, future.join()));
		}
		catch (CompletionException ex) {
			pending.values().forEach(f -> f.cancel(true));
			Throwable cause = ex.getCause() == null ? ex : ex.getCause();
			throw cause instanceof BacktestDataException data ? data
					: new BacktestDataException("Fetching " + day + " failed: " + cause.getMessage(), cause);
		}
		return new DayBatch(day, bars);
	}

	private List<OhlcvBar> fetchSymbol(LocalDate day, String symbol) {
		List<OhlcvBar> bars = new ArrayList<>();
		ZMQ.Socket socket = newSocket();
		try {
			int chunks = 1;
			for (int chunk = 0; chunk < chunks; chunk++) {
				Reply reply = null;
				for (int attempt = 0; reply == null; attempt++) {
					reply = request(socket, new Request(day.toString(), symbol, chunk, properties.chunkSize()));
					if (reply == null) {
						socket.close();
						if (attempt >= properties.retries()) {
							throw new BacktestDataException("No reply for " + symbol + " " + day + " chunk " + chunk
									+ " from " + properties.endpoint() + " after " + (attempt + 1) + " attempts");
						}
						log.warn("No reply for {} {} chunk {}, retrying", symbol, day, chunk);
						socket = newSocket();
					}
				}
				validate(reply, day, symbol, chunk);
				chunks = reply.chunks();
				if (chunks > MAX_CHUNKS) {
					throw new BacktestDataException("Implausible chunk count " + chunks + " for " + symbol);
				}
				for (Bar bar : reply.bars()) {
					bars.add(toBar(bar, symbol));
				}
			}
			return bars;
		}
		finally {
			socket.close();
		}
	}

	private ZMQ.Socket newSocket() {
		ZMQ.Socket socket = context.createSocket(SocketType.REQ);
		socket.setLinger(0);
		socket.setReceiveTimeOut((int) properties.requestTimeout().toMillis());
		socket.connect(properties.endpoint());
		return socket;
	}

	/** @return the reply, or null if none arrived in time */
	private Reply request(ZMQ.Socket socket, Request request) {
		try {
			socket.send(mapper.writeValueAsBytes(request), 0);
			byte[] payload = socket.recv();
			return payload == null ? null : mapper.readValue(new String(payload, StandardCharsets.UTF_8), Reply.class);
		}
		catch (JacksonException ex) {
			throw new BacktestDataException("Malformed reply from history service: " + ex.getOriginalMessage(), ex);
		}
	}

	private static void validate(Reply reply, LocalDate day, String symbol, int chunk) {
		if (reply.error() != null) {
			throw new BacktestDataException("History service: " + reply.error());
		}
		if (!symbol.equals(reply.symbol()) || !day.toString().equals(reply.day()) || reply.chunk() == null
				|| reply.chunk() != chunk || reply.chunks() == null || reply.chunks() < 0 || reply.bars() == null) {
			throw new BacktestDataException("Unexpected reply for " + symbol + " " + day + " chunk " + chunk + ": "
					+ reply.symbol() + " " + reply.day() + " chunk " + reply.chunk() + "/" + reply.chunks());
		}
	}

	private static OhlcvBar toBar(Bar bar, String symbol) {
		if (bar.startTime() == null || bar.open() == null || bar.high() == null || bar.low() == null
				|| bar.close() == null || bar.volume() == null) {
			throw new BacktestDataException("Bar of " + symbol + " is missing a required field");
		}
		if (bar.symbol() != null && !bar.symbol().equals(symbol)) {
			throw new BacktestDataException("Bar of " + bar.symbol() + " in the reply for " + symbol);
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
		executor.shutdownNow();
		context.close();
	}

	record Request(String day, String symbol, int chunk, int chunkSize) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Reply(String symbol, String day, Integer chunk, Integer chunks, List<Bar> bars, String error) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Bar(String symbol, Long startTime, BigDecimal open, BigDecimal high, BigDecimal low, BigDecimal close,
			Long volume) {
	}
}
