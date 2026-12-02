package com.projectbrain.billing.api;

import java.time.LocalDate;
import java.util.UUID;

/** Numbers that run in sequence per organization, kind and year. Must run inside the sending transaction. */
public interface DocumentNumbers {

	/** Locks the counter row and returns the next number, for example {@code INV-2026-0007}. */
	String next(UUID orgId, DocumentKind kind, LocalDate issueDate);

	enum DocumentKind {

		QUOTATION("QUO"), INVOICE("INV");

		private final String prefix;

		DocumentKind(String prefix) {
			this.prefix = prefix;
		}

		public String prefix() {
			return prefix;
		}

	}

}
