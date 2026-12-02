package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Optional;

import com.projectbrain.billing.api.Money;

/** The report arithmetic, with no database: margin, AI cost in rupees, and when a margin cannot be shown. */
final class ReportMath {

	static final String MIXED_CURRENCY = "MIXED_CURRENCY";

	static final String NOT_INR = "NOT_INR";

	static final String NO_RATE = "NO_RATE";

	static final String OTHER_CURRENCY = "OTHER_CURRENCY";

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private ReportMath() {
	}

	/** Margin is revenue minus cost; the percent is of revenue and is null when revenue is 0. Both round half up. */
	static Margin margin(BigDecimal revenue, BigDecimal cost) {
		BigDecimal amount = Money.round(revenue.subtract(cost));
		BigDecimal percent = revenue.signum() == 0 ? null
				: amount.multiply(HUNDRED).divide(revenue, 2, RoundingMode.HALF_UP);
		return new Margin(amount, percent);
	}

	/** AI cost of one project in one calendar month: that bucket's dollars times the rate, rounded half up once. */
	static BigDecimal aiRupees(BigDecimal usd, BigDecimal rate) {
		return Money.round(usd.multiply(rate));
	}

	/**
	 * The reason a margin cannot be shown, if any, in this order: more than one invoice currency, revenue not in
	 * rupees, AI cost present but no exchange rate.
	 */
	static Optional<String> unavailable(String revenueCurrency, boolean mixedCurrencies, boolean hasAiCost,
			Optional<BigDecimal> rate) {
		if (mixedCurrencies) {
			return Optional.of(MIXED_CURRENCY);
		}
		if (revenueCurrency != null && !"INR".equals(revenueCurrency)) {
			return Optional.of(NOT_INR);
		}
		if (hasAiCost && rate.isEmpty()) {
			return Optional.of(NO_RATE);
		}
		return Optional.empty();
	}

	record Margin(BigDecimal amount, BigDecimal percent) {
	}

}
