package com.projectbrain.billing.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Totals for priced lines: each line and the tax round half up to 2 places, so stored totals never drift. */
public final class Money {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private Money() {
	}

	public static Totals totals(List<Line> lines, BigDecimal taxPercent) {
		List<BigDecimal> amounts = new ArrayList<>(lines.size());
		BigDecimal subtotal = BigDecimal.ZERO.setScale(2);
		for (Line line : lines) {
			BigDecimal amount = round(line.quantity().multiply(line.unitPrice()));
			amounts.add(amount);
			subtotal = subtotal.add(amount);
		}
		BigDecimal tax = taxPercent == null ? BigDecimal.ZERO.setScale(2)
				: subtotal.multiply(taxPercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
		return new Totals(List.copyOf(amounts), subtotal, tax, subtotal.add(tax));
	}

	public static BigDecimal round(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}

	public record Line(BigDecimal quantity, BigDecimal unitPrice) {
	}

	public record Totals(List<BigDecimal> lineAmounts, BigDecimal subtotal, BigDecimal taxAmount, BigDecimal total) {
	}

}
