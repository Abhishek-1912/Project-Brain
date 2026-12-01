package com.projectbrain.billing;

import java.time.LocalDate;
import java.util.UUID;

import com.projectbrain.billing.api.DocumentNumbers;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class DocumentNumbersImpl implements DocumentNumbers {

	private final JdbcClient jdbc;

	DocumentNumbersImpl(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String next(UUID orgId, DocumentKind kind, LocalDate issueDate) {
		int year = issueDate.getYear();
		jdbc.sql("""
				INSERT INTO brain.document_counters (organization_id, kind, year, last_number)
				VALUES (:orgId, :kind, :year, 0) ON CONFLICT DO NOTHING
				""").param("orgId", orgId).param("kind", kind.name()).param("year", year).update();
		int last = jdbc.sql("""
				SELECT last_number FROM brain.document_counters
				WHERE organization_id = :orgId AND kind = :kind AND year = :year FOR UPDATE
				""").param("orgId", orgId).param("kind", kind.name()).param("year", year).query(Integer.class).single();
		int next = last + 1;
		jdbc.sql("""
				UPDATE brain.document_counters SET last_number = :next
				WHERE organization_id = :orgId AND kind = :kind AND year = :year
				""").param("next", next).param("orgId", orgId).param("kind", kind.name()).param("year", year).update();
		return "%s-%d-%04d".formatted(kind.prefix(), year, next);
	}

}
