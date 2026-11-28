package com.alert_service.api;

import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.stereotype.Component;

import com.alert_service.backtest.BacktestEvent;
import com.alert_service.backtest.BacktestPublisher;

/** Publishes the progress of a run to {@code /topic/backtests/{runId}}. */
@Component
public class StompBacktestPublisher implements BacktestPublisher {

	private final SimpMessagingTemplate messaging;

	public StompBacktestPublisher(SimpMessagingTemplate messaging) {
		this.messaging = messaging;
	}

	@Override
	public void publish(BacktestEvent event) {
		messaging.convertAndSend(StompConfig.BACKTESTS_TOPIC + event.runId(), event);
	}
}
