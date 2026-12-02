package com.projectbrain.commercial;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import com.projectbrain.commercial.QuotationStore.Line;
import com.projectbrain.commercial.QuotationStore.Quotation;

/** A quotation as the API returns it. Money is sent as strings; expired is worked out when read. */
record QuotationView(UUID id, UUID opportunityId, String number, String title, String currency, LocalDate validUntil,
		String notes, String taxLabel, String taxPercent, String subtotal, String taxAmount, String total, String status,
		boolean expired, UUID revisedFromId, OffsetDateTime sentAt, OffsetDateTime outcomeAt, List<LineView> lines,
		long version) {

	static QuotationView of(Quotation q, List<Line> lines, LocalDate today) {
		boolean expired = "SENT".equals(q.status()) && q.validUntil() != null && q.validUntil().isBefore(today);
		return new QuotationView(q.id(), q.opportunityId(), q.number(), q.title(), q.currency(), q.validUntil(),
				q.notes(), q.taxLabel(), CommercialViews.money(q.taxPercent()), CommercialViews.money(q.subtotal()),
				CommercialViews.money(q.taxAmount()), CommercialViews.money(q.total()), q.status(), expired,
				q.revisedFromId(), q.sentAt(), q.outcomeAt(), lines.stream().map(LineView::of).toList(), q.version());
	}

	record LineView(int position, String description, String quantity, String unitPrice, String amount) {

		static LineView of(Line l) {
			return new LineView(l.position(), l.description(), CommercialViews.money(l.quantity()),
					CommercialViews.money(l.unitPrice()), CommercialViews.money(l.amount()));
		}

	}

}
