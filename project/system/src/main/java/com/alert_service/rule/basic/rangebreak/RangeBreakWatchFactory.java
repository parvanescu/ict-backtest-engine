package com.alert_service.rule.basic.rangebreak;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.alert_service.rule.BasicRuleDescriptor;
import com.alert_service.rule.BasicRuleFactory;
import com.alert_service.rule.RuleKey;
import com.alert_service.rule.WatchSchedule;
import com.alert_service.rule.WatchScheduled;
import com.alert_service.timegrid.TimeGrid;

@Component
public class RangeBreakWatchFactory implements BasicRuleFactory, WatchScheduled<RangeBreakWatchFactory> {

	private final TimeGrid grid;
	private final WatchSchedule schedule;

	@Autowired
	public RangeBreakWatchFactory(TimeGrid grid) {
		this(grid, WatchSchedule.DEFAULT);
	}

	private RangeBreakWatchFactory(TimeGrid grid, WatchSchedule schedule) {
		this.grid = grid;
		this.schedule = schedule;
	}

	@Override
	public RangeBreakWatchFactory withSchedule(WatchSchedule schedule) {
		return new RangeBreakWatchFactory(grid, schedule);
	}

	@Override
	public BasicRuleDescriptor descriptor() {
		return RangeBreakWatch.DESCRIPTOR;
	}

	@Override
	public RangeBreakWatch create(RuleKey key, String symbol) {
		return new RangeBreakWatch(key, symbol, grid, schedule);
	}
}
