package com.projectbrain.delivery;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** One-time tickets a worker exchanges for its run's credentials. Only a hash is stored. */
@Component
class WorkerTickets {

	/** A worker must claim its run within this time. */
	static final int LIFETIME_SECONDS = 120;

	record Redeemed(UUID orgId, UUID runId, UUID requestedBy) {
	}

	private final SecureRandom random = new SecureRandom();

	private final JdbcClient jdbc;

	WorkerTickets(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Must run inside an organization transaction. Returns the ticket, which cannot be read again. */
	String issue(UUID orgId, UUID runId) {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		String ticket = "pbw_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		jdbc.sql("""
				INSERT INTO brain.worker_tickets (id, organization_id, ai_run_id, ticket_hash, expires_at)
				VALUES (:id, :orgId, :runId, :hash, now() + make_interval(secs => :seconds))
				""")
			.param("id", UUID.randomUUID())
			.param("orgId", orgId)
			.param("runId", runId)
			.param("hash", hash(ticket))
			.param("seconds", LIFETIME_SECONDS)
			.update();
		return ticket;
	}

	/** Marks the ticket used. Empty if it is wrong, used, expired, or its run is no longer queued. */
	Optional<Redeemed> redeem(String ticket) {
		if (ticket == null || ticket.isBlank() || ticket.length() > 200) {
			return Optional.empty();
		}
		return jdbc.sql("SELECT org_id, run_id, requested_by FROM brain.redeem_worker_ticket(:hash)")
			.param("hash", hash(ticket))
			.query((row, n) -> new Redeemed(row.getObject("org_id", UUID.class), row.getObject("run_id", UUID.class),
					row.getObject("requested_by", UUID.class)))
			.optional();
	}

	private static byte[] hash(String ticket) {
		try {
			return MessageDigest.getInstance("SHA-256").digest(ticket.getBytes(StandardCharsets.UTF_8));
		}
		catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
