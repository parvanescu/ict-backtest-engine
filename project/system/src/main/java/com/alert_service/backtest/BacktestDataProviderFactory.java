package com.alert_service.backtest;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.alert_service.marketdata.DataType;
import com.alert_service.marketdata.MarketDataDecoder;
import com.alert_service.marketdata.OhlcvBar;
import com.alert_service.marketdata.Topic;
import com.alert_service.marketdata.zmq.DataProvider;
import com.alert_service.marketdata.zmq.DataProviderFactory;

/**
 * Plugs the backtest into {@code ProviderManager}: rules subscribe to {@code OHLCV.<symbol>} exactly as they do
 * live, and {@link #publish} hands each bar to the provider of its symbol. Bars of a symbol no rule subscribed to
 * are dropped. One factory serves one run.
 */
final class BacktestDataProviderFactory implements DataProviderFactory {

	private final Map<Topic, BacktestDataProvider<?>> providers = new ConcurrentHashMap<>();

	@Override
	public <E> DataProvider<E> create(Topic topic, MarketDataDecoder<E> decoder, Runnable onEmpty) {
		BacktestDataProvider<E> provider = new BacktestDataProvider<>(topic, onEmpty, () -> providers.remove(topic));
		providers.put(topic, provider);
		return provider;
	}

	/** @return whether a rule consumes the bar's symbol */
	boolean publish(OhlcvBar bar) {
		@SuppressWarnings("unchecked")
		BacktestDataProvider<OhlcvBar> provider = (BacktestDataProvider<OhlcvBar>) providers
			.get(new Topic(DataType.OHLCV, bar.symbol()));
		if (provider == null) {
			return false;
		}
		provider.publish(bar);
		return true;
	}
}
