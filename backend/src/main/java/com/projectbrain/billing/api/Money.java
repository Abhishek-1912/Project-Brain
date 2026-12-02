package com.projectbrain.billing.api;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

import com.projectbrain.shared.web.UnprocessableException;

/** Totals for priced lines: each line and the tax round half up to 2 places, so stored totals never drift. */
public final class Money {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	/** The largest amount a numeric(14, 2) column holds. */
	private static final BigDecimal MAX = new BigDecimal("999999999999.99");

	private Money() {
	}

	public static Totals totals(List<Line> lines, BigDecimal taxPercent) {
		List<BigDecimal> amounts = new ArrayList<>(lines.size());
		BigDecimal subtotal = BigDecimal.ZERO.setScale(2);
		for (Line line : lines) {
			BigDecimal amount = requireInRange(round(line.quantity().multiply(line.unitPrice())));
			amounts.add(amount);
			subtotal = subtotal.add(amount);
		}
		BigDecimal tax = taxPercent == null ? BigDecimal.ZERO.setScale(2)
				: subtotal.multiply(taxPercent).divide(HUNDRED, 2, RoundingMode.HALF_UP);
		return new Totals(List.copyOf(amounts), requireInRange(subtotal), tax, requireInRange(subtotal.add(tax)));
	}

	/** Refuses an amount the database cannot hold, with a 422 instead of a server error. */
	public static BigDecimal requireInRange(BigDecimal value) {
		if (value.abs().compareTo(MAX) > 0) {
			throw new UnprocessableException("This amount is too large.");
		}
		return value;
	}

	public static BigDecimal round(BigDecimal value) {
		return value.setScale(2, RoundingMode.HALF_UP);
	}

	public record Line(BigDecimal quantity, BigDecimal unitPrice) {
	}

	public record Totals(List<BigDecimal> lineAmounts, BigDecimal subtotal, BigDecimal taxAmount, BigDecimal total) {
	}

}
