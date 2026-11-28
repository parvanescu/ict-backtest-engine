package com.alert_service.backtest;

import com.alert_service.event.ListenerList;
import com.alert_service.event.Listener;
import com.alert_service.event.Subscription;
import com.alert_service.marketdata.Topic;
import com.alert_service.marketdata.zmq.DataProvider;

/**
 * A provider that publishes what it is handed instead of receiving from a socket. It has no thread: the backtest
 * calls {@link #publish} from the one thread that runs the day.
 */
final class BacktestDataProvider<E> implements DataProvider<E> {

	private final Topic topic;
	private final ListenerList<E> listeners;
	private final Runnable onClosed;

	BacktestDataProvider(Topic topic, Runnable onEmpty, Runnable onClosed) {
		this.topic = topic;
		this.listeners = new ListenerList<>(topic.toString(), onEmpty);
		this.onClosed = onClosed;
	}

	void publish(E event) {
		listeners.dispatch(event);
	}

	@Override
	public Topic topic() {
		return topic;
	}

	@Override
	public Subscription subscribe(String subscriberId, Listener<? super E> listener) {
		return listeners.subscribe(subscriberId, listener);
	}

	@Override
	public boolean hasListeners() {
		return !listeners.isEmpty();
	}

	@Override
	public void close() {
		onClosed.run();
	}
}
