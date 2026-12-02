package com.projectbrain.commercial;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneId;

/** Small helpers shared by the commercial module. */
final class CommercialViews {

	static final ZoneId INDIA = ZoneId.of("Asia/Kolkata");

	static final String ONLY_DRAFTS = "Only drafts can be changed.";

	private CommercialViews() {
	}

	static LocalDate today() {
		return LocalDate.now(INDIA);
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
