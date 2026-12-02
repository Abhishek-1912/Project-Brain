package com.projectbrain.billing;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Small text helpers shared by the billing module. */
final class BillingText {

	private BillingText() {
	}

	/** Trims, and turns blank text into null. */
	static String clean(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.strip();
		return trimmed.isEmpty() ? null : trimmed;
	}

	/** Money as a string with 2 decimals, so JSON never turns it into a floating-point number. */
	static String money(BigDecimal value) {
		return value == null ? null : value.setScale(2, RoundingMode.HALF_UP).toPlainString();
	}

}
