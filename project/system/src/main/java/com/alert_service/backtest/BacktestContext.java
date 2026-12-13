package com.alert_service.backtest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import com.alert_service.closing.ClosingOutcome;
import com.alert_service.closing.OpenAlertBook;
import com.alert_service.event.Subscription;
import com.alert_service.marketdata.MarketDataDecoder;
import com.alert_service.marketdata.OhlcvBar;
import com.alert_service.marketdata.zmq.ProviderManager;
import com.alert_service.rule.AggregateRuleFactory;
import com.alert_service.rule.BasicRuleFactory;
import com.alert_service.rule.RuleKey;
import com.alert_service.rule.RuleRegistry;
import com.alert_service.rule.RuleResult;

/**
 * The rules of one backtest run, wired exactly like the live ones (same factories, same registry, same providers
 * interface) but private to the run: no live rule state is touched, and runs can go in parallel. Rules run on the
 * thread that calls {@link #feed}.
 */
final class BacktestContext implements AutoCloseable {

	private static final String SUBSCRIBER_ID = "Backtest";

	private final BacktestDataProviderFactory providers = new BacktestDataProviderFactory();
	private final RuleRegistry registry;
	private final List<Subscription> subscriptions = new ArrayList<>();
	private OpenAlertBook book;
	private Consumer<RuleResult> outcomes = result -> {
	};

	BacktestContext(List<BasicRuleFactory> basicRules, List<AggregateRuleFactory> aggregateRules,
			List<MarketDataDecoder<?>> decoders) {
		this.registry = new RuleRegistry(basicRules, aggregateRules, new ProviderManager(providers, decoders), true);
	}

	RuleRegistry registry() {
		return registry;
	}

	/** Starts the rule {@code key}; its results go to {@code sink} on the feeding thread. */
	void attach(RuleKey key, Consumer<RuleResult> sink) {
		subscriptions.add(registry.subscribe(key, SUBSCRIBER_ID, sink::accept).subscription());
	}

	/** Follows fired alerts with {@code book}; how they ended goes to {@code sink} on the feeding thread. */
	void follow(OpenAlertBook book, Consumer<RuleResult> sink) {
		this.book = book;
		this.outcomes = sink;
	}

	/** Starts following the setup of a result, if it has one and the run follows alerts. */
	void track(RuleResult result) {
		if (book != null && result.setup() != null) {
			book.add(result.setup()).forEach(this::ended);
		}
	}

	/** The day's bars ran out: ends every alert still open. */
	void endDay() {
		if (book != null) {
			book.drain().forEach(this::ended);
		}
	}

	private void ended(ClosingOutcome outcome) {
		outcomes.accept(outcome.toResult());
	}

	/** Publishes a day in time order; the rules keep their state, and reset it themselves on a new trading day. */
	long feed(DayBatch batch, BooleanSupplier cancelled) {
		return DayFeeder.feed(batch, this::publish, cancelled);
	}

	private void publish(OhlcvBar bar) {
		providers.publish(bar);
		if (book != null) {
			book.onBar(bar).forEach(this::ended);
		}
	}

	@Override
	public void close() {
		subscriptions.forEach(Subscription::close);
		subscriptions.clear();
	}
}
