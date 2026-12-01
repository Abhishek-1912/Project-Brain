package com.projectbrain.crm;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

/** What the CRM API returns. */
final class CrmViews {

	private CrmViews() {
	}

	record LeadView(UUID id, String companyName, String contactName, String email, String phone, String source,
			String status, String lostReason, UUID ownerUserId, String notes, UUID clientId, LocalDate nextFollowUpOn,
			OffsetDateTime createdAt, OffsetDateTime updatedAt, long version) {
	}

	record LeadDetail(LeadView lead, List<OpportunityView> opportunities, List<FollowUpView> followUps) {
	}

	record OpportunityView(UUID id, UUID leadId, UUID clientId, String title, BigDecimal estimatedValue,
			String currency, String stage, LocalDate expectedCloseDate, UUID projectId, OffsetDateTime createdAt,
			long version) {
	}

	record FollowUpView(UUID id, UUID leadId, UUID clientId, UUID opportunityId, String kind, String summary,
			OffsetDateTime happenedAt, LocalDate nextFollowUpOn, UUID createdBy, OffsetDateTime createdAt) {
	}

	/** A cleaned email address, or null when blank. */
	static String email(String value) {
		String email = clean(value);
		if (email != null && (email.length() < 3 || !email.contains("@"))) {
			throw new com.projectbrain.shared.web.UnprocessableException("Enter a valid email address.");
		}
		return email;
	}

	/** Trims text and turns blank text into null, so optional fields are either absent or real. */
	static String clean(String value) {
		if (value == null) {
			return null;
		}
		String stripped = value.strip();
		return stripped.isEmpty() ? null : stripped;
	}

}
