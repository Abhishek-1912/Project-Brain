package com.projectbrain.profitability;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.Optional;

import org.junit.jupiter.api.Test;

class ReportMathTest {

	@Test
	void marginIsRevenueMinusCostWithAPercentOfRevenue() {
		ReportMath.Margin margin = ReportMath.margin(new BigDecimal("1000"), new BigDecimal("600"));
		assertThat(margin.amount()).isEqualByComparingTo("400.00");
		assertThat(margin.percent()).isEqualByComparingTo("40.00");
	}

	@Test
	void noRevenueGivesNoPercent() {
		ReportMath.Margin margin = ReportMath.margin(BigDecimal.ZERO, new BigDecimal("300"));
		assertThat(margin.amount()).isEqualByComparingTo("-300.00");
		assertThat(margin.percent()).isNull();
	}

	@Test
	void aiRupeesRoundsOnceHalfUp() {
		assertThat(ReportMath.aiRupees(new BigDecimal("1.234567"), new BigDecimal("83.5"))).isEqualByComparingTo("103.09");
	}

	@Test
	void theUnavailableReasonsHaveAFixedOrder() {
		Optional<BigDecimal> noRate = Optional.empty();
		Optional<BigDecimal> rate = Optional.of(new BigDecimal("83.5"));
		assertThat(ReportMath.unavailable("USD", true, true, noRate)).contains("MIXED_CURRENCY");
		assertThat(ReportMath.unavailable("USD", false, true, noRate)).contains("NOT_INR");
		assertThat(ReportMath.unavailable("INR", false, true, noRate)).contains("NO_RATE");
		assertThat(ReportMath.unavailable("INR", false, false, noRate)).isEmpty();
		assertThat(ReportMath.unavailable("INR", false, true, rate)).isEmpty();
	}

}
