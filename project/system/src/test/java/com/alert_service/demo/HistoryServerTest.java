package com.alert_service.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.alert_service.backtest.BacktestProperties;
import com.alert_service.backtest.DayBatch;
import com.alert_service.backtest.ZmqReqRepBacktestAdapter;

import tools.jackson.databind.json.JsonMapper;

class HistoryServerTest {

	private static final List<String> SYMBOLS = List.of("ES", "NQ", "YM", "RTY");

	@Test
	void servesWeekdaysOfTheSpanOnlyAndEveryDayLooksTheSame() throws Exception {
		LocalDate monday = LocalDate.of(2026, 10, 12);
		try (HistoryServer server = new HistoryServer("tcp://127.0.0.1:*", monday, monday.plusDays(8), null);
				ZmqReqRepBacktestAdapter adapter = new ZmqReqRepBacktestAdapter(
						new BacktestProperties(server.endpoint(), Duration.ofSeconds(5), 0, 3600, 366, 10),
						JsonMapper.builder().build())) {
			for (int offset = 0; offset <= 10; offset++) {
				LocalDate day = monday.plusDays(offset);
				DayBatch batch = adapter.fetchDay(day, SYMBOLS);
				boolean open = offset <= 8 && day.getDayOfWeek().getValue() <= 5;
				assertThat(batch.isEmpty()).as(day.toString()).isEqualTo(!open);
				if (open) {
					batch.bars().values().forEach(bars -> assertThat(bars).hasSize(5_400));
				}
			}
			assertThat(adapter.fetchDay(monday, SYMBOLS).bars().get("ES"))
				.isEqualTo(adapter.fetchDay(monday, SYMBOLS).bars().get("ES"));
			assertThat(adapter.fetchDay(monday, SYMBOLS).bars().get("ES"))
				.isNotEqualTo(adapter.fetchDay(monday.plusDays(1), SYMBOLS).bars().get("ES"));
		}
	}

	@Test
	void scenariosTakeTurnsByDateUnlessOneIsFixed() throws Exception {
		LocalDate day = LocalDate.of(2026, 10, 12);
		try (HistoryServer rotating = new HistoryServer("tcp://127.0.0.1:*", day, day.plusDays(30), null);
				HistoryServer fixed = new HistoryServer("tcp://127.0.0.1:*", day, day.plusDays(30),
						Scenarios.byId("no-event").orElseThrow())) {
			assertThat(java.util.stream.IntStream.range(0, 4).mapToObj(i -> rotating.scenarioOn(day.plusDays(i)).id()))
				.doesNotHaveDuplicates();
			assertThat(rotating.scenarioOn(day).id()).isEqualTo(rotating.scenarioOn(day.plusDays(4)).id());
			assertThat(fixed.scenarioOn(day.plusDays(3)).id()).isEqualTo("no-event");
		}
	}
}
