package com.alert_service.api;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.alert_service.backtest.BacktestConfig;
import com.alert_service.backtest.BacktestRun;
import com.alert_service.backtest.BacktestRunService;
import com.alert_service.backtest.BacktestRunService.RuleInfo;
import com.alert_service.signal.Signal;

/**
 * Backtest runs. A client starts a run with POST, subscribes to {@code /topic/backtests/{runId}} for progress, and
 * fetches the run once to catch up on what it missed (merging by day). Alerts of a day are fetched when its row is
 * opened.
 */
@RestController
@RequestMapping("/api/backtests")
public class BacktestController {

	private final BacktestRunService runs;

	public BacktestController(BacktestRunService runs) {
		this.runs = runs;
	}

	public record Catalog(boolean available, List<RuleInfo> rules, List<BacktestRunService.ClosingInfo> closing,
			List<String> windows) {
	}

	/** The rule types that can be picked, and whether a history service is configured. */
	@GetMapping("/catalog")
	public Catalog catalog() {
		return new Catalog(runs.available(), runs.rules(), runs.closingStrategies(),
				List.of("1-2", "2-3", "3-4"));
	}

	@PostMapping(consumes = "application/json")
	public ResponseEntity<BacktestRun> start(@RequestBody BacktestConfig config) {
		return ResponseEntity.status(HttpStatus.ACCEPTED).body(runs.start(config));
	}

	@GetMapping
	public List<BacktestRun> list() {
		return runs.runs();
	}

	@GetMapping("/{runId}")
	public ResponseEntity<?> run(@PathVariable String runId) {
		return runs.run(runId).<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> notFound(runId));
	}

	@DeleteMapping("/{runId}")
	public ResponseEntity<?> cancel(@PathVariable String runId) {
		return runs.cancel(runId) ? ResponseEntity.accepted().build() : notFound(runId);
	}

	@GetMapping("/{runId}/days/{day}/signals")
	public ResponseEntity<?> signals(@PathVariable String runId, @PathVariable String day) {
		LocalDate date = LocalDate.parse(day);
		return runs.signals(runId, date)
			.<ResponseEntity<?>>map(ResponseEntity::ok)
			.orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND)
				.body(Map.of("error", "No day " + day + " in run " + runId)));
	}

	private static ResponseEntity<?> notFound(String runId) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "No running or stored run " + runId));
	}

	@ExceptionHandler({ IllegalArgumentException.class, DateTimeParseException.class })
	public ResponseEntity<Map<String, String>> badRequest(RuntimeException ex) {
		return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
	}

	@ExceptionHandler(IllegalStateException.class)
	public ResponseEntity<Map<String, String>> unavailable(IllegalStateException ex) {
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", ex.getMessage()));
	}
}
