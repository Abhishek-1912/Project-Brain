package com.projectbrain.portal;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Portal invites and client users, as the team manages them. Every method must run inside an organization transaction. */
@Component
class PortalAccessStore {

	private final JdbcClient jdbc;

	PortalAccessStore(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	void insertInvite(UUID orgId, UUID id, UUID clientId, UUID contactId, String email, String tokenHash, UUID by,
			OffsetDateTime expiresAt) {
		jdbc.sql("""
				INSERT INTO brain.client_portal_invites (id, organization_id, client_id, contact_id, email, token_hash,
				    created_by, expires_at)
				VALUES (:id, :orgId, :clientId, :contactId, :email, :tokenHash, :by, :expiresAt)
				""")
			.param("id", id)
			.param("orgId", orgId)
			.param("clientId", clientId)
			.param("contactId", contactId)
			.param("email", email)
			.param("tokenHash", tokenHash)
			.param("by", by)
			.param("expiresAt", expiresAt)
			.update();
	}

	/** Cancels the contact's pending invite, expired or not. Returns how many were cancelled. */
	int cancelPending(UUID orgId, UUID contactId, UUID by) {
		return jdbc.sql("""
				UPDATE brain.client_portal_invites SET cancelled_by = :by, cancelled_at = now()
				WHERE organization_id = :orgId AND contact_id = :contactId AND accepted_at IS NULL AND cancelled_at IS NULL
				""")
			.param("orgId", orgId)
			.param("contactId", contactId)
			.param("by", by)
			.update();
	}

	/** The contact of a pending invite, if the invite is pending. */
	Optional<UUID> pendingInviteContact(UUID orgId, UUID inviteId) {
		return jdbc.sql("""
				SELECT contact_id FROM brain.client_portal_invites
				WHERE organization_id = :orgId AND id = :id AND accepted_at IS NULL AND cancelled_at IS NULL
				""")
			.param("orgId", orgId)
			.param("id", inviteId)
			.query(UUID.class)
			.optional();
	}

	int deleteClientUser(UUID orgId, UUID contactId) {
		return jdbc.sql("DELETE FROM brain.client_users WHERE organization_id = :orgId AND contact_id = :contactId")
			.param("orgId", orgId)
			.param("contactId", contactId)
			.update();
	}

	boolean anyClientUser(UUID orgId, UUID clientId) {
		return jdbc.sql("SELECT EXISTS (SELECT 1 FROM brain.client_users WHERE organization_id = :orgId "
				+ "AND client_id = :clientId)")
			.param("orgId", orgId)
			.param("clientId", clientId)
			.query(Boolean.class)
			.single();
	}

	/** Each contact's portal state: ACTIVE with a client user, INVITED with an unexpired pending invite, else NONE. */
	List<ContactAccess> access(UUID orgId, UUID clientId) {
		return jdbc.sql("""
				SELECT c.id AS contact_id, c.name,
				    EXISTS (SELECT 1 FROM brain.client_users u
				            WHERE u.organization_id = c.organization_id AND u.contact_id = c.id) AS active,
				    i.id AS invite_id, i.expires_at
				FROM brain.contacts c
				LEFT JOIN brain.client_portal_invites i
				    ON i.organization_id = c.organization_id AND i.contact_id = c.id
				   AND i.accepted_at IS NULL AND i.cancelled_at IS NULL AND i.expires_at > now()
				WHERE c.organization_id = :orgId AND c.client_id = :clientId
				ORDER BY lower(c.name), c.id
				""")
			.param("orgId", orgId)
			.param("clientId", clientId)
			.query((row, n) -> {
				boolean active = row.getBoolean("active");
				UUID invite = row.getObject("invite_id", UUID.class);
				String state = active ? "ACTIVE" : invite != null ? "INVITED" : "NONE";
				return new ContactAccess(row.getObject("contact_id", UUID.class), row.getString("name"), state,
						active ? null : invite, active ? null : row.getObject("expires_at", OffsetDateTime.class));
			})
			.list();
	}

	record ContactAccess(UUID contactId, String name, String state, UUID inviteId, OffsetDateTime expiresAt) {
	}

}
