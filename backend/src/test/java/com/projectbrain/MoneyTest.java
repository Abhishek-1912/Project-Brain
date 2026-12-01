package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import com.projectbrain.billing.api.Money;
import org.junit.jupiter.api.Test;

class MoneyTest {

	@Test
	void lineAmountsRoundHalfUpToTwoPlaces() {
		Money.Totals totals = Money.totals(List.of(new Money.Line(new BigDecimal("2"), new BigDecimal("333.335"))), null);
		assertThat(totals.lineAmounts()).containsExactly(new BigDecimal("666.67"));
		assertThat(totals.subtotal()).isEqualTo(new BigDecimal("666.67"));
	}

	@Test
	void taxIsWorkedOutOnTheSubtotal() {
		Money.Totals totals = Money.totals(List.of(new Money.Line(BigDecimal.ONE, new BigDecimal("100.00")),
				new Money.Line(BigDecimal.ONE, new BigDecimal("0.01"))), new BigDecimal("18"));
		assertThat(totals.subtotal()).isEqualTo(new BigDecimal("100.01"));
		assertThat(totals.taxAmount()).isEqualTo(new BigDecimal("18.00"));
		assertThat(totals.total()).isEqualTo(new BigDecimal("118.01"));
	}

	@Test
	void noTaxPercentMeansNoTax() {
		Money.Totals totals = Money.totals(List.of(new Money.Line(BigDecimal.ONE, new BigDecimal("50"))), null);
		assertThat(totals.taxAmount()).isEqualTo(new BigDecimal("0.00"));
		assertThat(totals.total()).isEqualTo(new BigDecimal("50.00"));
	}

}
