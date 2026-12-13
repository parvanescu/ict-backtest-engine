package com.alert_service.rule.aggregate.sequencerangesweep;

import java.util.List;

import org.springframework.stereotype.Component;

import com.alert_service.rule.AggregateRuleDescriptor;
import com.alert_service.rule.AggregateRuleFactory;
import com.alert_service.rule.RuleKey;
import com.alert_service.rule.WatchSchedule;
import com.alert_service.rule.WatchScheduled;
import com.alert_service.timegrid.TimeGrid;

@Component
public class SequenceRangeSweepFactory implements AggregateRuleFactory, WatchScheduled<SequenceRangeSweepFactory> {

	private final WatchSchedule schedule;

	public SequenceRangeSweepFactory() {
		this(WatchSchedule.DEFAULT);
	}

	private SequenceRangeSweepFactory(WatchSchedule schedule) {
		this.schedule = schedule;
	}

	@Override
	public SequenceRangeSweepFactory withSchedule(WatchSchedule schedule) {
		return new SequenceRangeSweepFactory(schedule);
	}

	@Override
	public AggregateRuleDescriptor descriptor() {
		return SequenceRangeSweep.DESCRIPTOR;
	}

	@Override
	public SequenceRangeSweep create(RuleKey key, List<String> symbols) {
		return new SequenceRangeSweep(key, TimeGrid.cme(), schedule);
	}
}
