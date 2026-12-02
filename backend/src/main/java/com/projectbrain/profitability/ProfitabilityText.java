package com.projectbrain.profitability;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Small text helpers shared by the profitability module. */
final class ProfitabilityText {

	private ProfitabilityText() {
	}

	/** Money (or hours) as a string with 2 decimals, so JSON never turns it into a floating-point number. */
	static String money(BigDecimal value) {
		return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

	/** US dollars as a string with 6 decimals, the precision the usage records keep. */
	static String usd(BigDecimal value) {
		return value == null ? null : value.setScale(6, RoundingMode.HALF_UP).toPlainString();
	}

	/** The exchange rate as a string with 4 decimals. */
	static String rate(BigDecimal value) {
		return value == null ? null : value.setScale(4, RoundingMode.HALF_UP).toPlainString();
	}

	/** Trims, and turns blank text into null. */
	static String clean(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip();
		return trimmed.isEmpty() ? null : trimmed;
	}

}
