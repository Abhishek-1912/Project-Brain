package com.projectbrain.portal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.crm.api.ClientDirectory.ContactRef;
import com.projectbrain.identity.api.CurrentUser;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.identity.api.ProfileProvisioner;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.portal.PortalAccessStore.ContactAccess;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** Inviting client contacts to the portal, accepting those invites, and removing access. */
@Service
class PortalInviteService {

	private static final int INVITE_DAYS = 7;

	private final PortalAccessStore store;

	private final ClientDirectory clients;

	private final OrgTx orgTx;

	private final PortalTx portalTx;

	private final CurrentUserProvider currentUser;

	private final ProfileProvisioner profiles;

	private final AuditLog auditLog;

	private final JdbcClient jdbc;

	PortalInviteService(PortalAccessStore store, ClientDirectory clients, OrgTx orgTx, PortalTx portalTx,
			CurrentUserProvider currentUser, ProfileProvisioner profiles, AuditLog auditLog, JdbcClient jdbc) {
		this.store = store;
		this.clients = clients;
		this.orgTx = orgTx;
		this.portalTx = portalTx;
		this.currentUser = currentUser;
		this.profiles = profiles;
		this.auditLog = auditLog;
		this.jdbc = jdbc;
	}

	/** Replaces any pending invite for the contact. The token is returned once and only its hash is kept. */
	CreatedInvite create(UUID orgId, UUID contactId) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			ContactRef contact = clients.contact(orgId, contactId)
				.orElseThrow(() -> new NotFoundException("Contact not found."));
			if (contact.email() == null) {
				throw new UnprocessableException("Add an email address to invite this contact.");
			}
			store.cancelPending(orgId, contactId, actor);
			String token = PortalTokens.generate();
			UUID id = UUID.randomUUID();
			OffsetDateTime expiresAt = OffsetDateTime.now(ZoneOffset.UTC).plusDays(INVITE_DAYS);
			store.insertInvite(orgId, id, contact.clientId(), contactId, contact.email(), PortalTokens.hash(token), actor,
					expiresAt);
			auditLog.record(orgId, "PORTAL_INVITE_CREATED", "CLIENT", contact.clientId(),
					Map.of("contactId", contactId.toString()));
			return new CreatedInvite(id, token, expiresAt);
		});
	}

	void cancel(UUID orgId, UUID inviteId) {
		UUID actor = currentUser.get().id();
		orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			UUID contactId = store.pendingInviteContact(orgId, inviteId)
				.orElseThrow(() -> new NotFoundException("Invite not found."));
			store.cancelPending(orgId, contactId, actor);
			ContactRef contact = clients.contact(orgId, contactId).orElseThrow();
			auditLog.record(orgId, "PORTAL_INVITE_CANCELLED", "CLIENT", contact.clientId(),
					Map.of("contactId", contactId.toString()));
			return null;
		});
	}

	void revoke(UUID orgId, UUID contactId) {
		orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			ContactRef contact = clients.contact(orgId, contactId)
				.orElseThrow(() -> new NotFoundException("Contact not found."));
			if (store.deleteClientUser(orgId, contactId) == 0) {
				throw new NotFoundException("This contact has no portal access.");
			}
			auditLog.record(orgId, "PORTAL_ACCESS_REVOKED", "CLIENT", contact.clientId(),
					Map.of("contactId", contactId.toString()));
			return null;
		});
	}

	List<ContactAccess> access(UUID orgId, UUID clientId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			clients.client(orgId, clientId).orElseThrow(() -> new NotFoundException("Client not found."));
			return store.access(orgId, clientId);
		});
	}

	/** Cancels the contact's pending invite when its email changes. Runs in the transaction that changed it. */
	void onEmailChanged(UUID orgId, UUID contactId) {
		store.cancelPending(orgId, contactId, currentUser.get().id());
	}

	/** Every refusal is the same 404, so a token reveals nothing about why it failed. */
	UUID accept(String token) {
		if (token == null || token.isBlank() || token.length() > PortalTokens.MAX_LENGTH) {
			throw notFound();
		}
		CurrentUser user = currentUser.get();
		String hash = PortalTokens.hash(token);
		return portalTx.asUser(() -> {
			profiles.ensureExists(user);
			// The token holds the current confirmed email, while the profile may predate an email change.
			jdbc.sql("UPDATE brain.profiles SET email = :email, updated_at = now(), version = version + 1 "
					+ "WHERE id = :id AND email <> :email")
				.param("email", user.email())
				.param("id", user.id())
				.update();
			return jdbc.sql("SELECT brain.accept_portal_invite(:hash)")
				.param("hash", hash)
				.query(UUID.class)
				.optional()
				.orElseThrow(PortalInviteService::notFound);
		});
	}

	List<PortalClient> myClients() {
		return portalTx.asUser(() -> jdbc.sql("SELECT client_id, client_name, organization_name FROM brain.my_portal_clients()")
			.query((row, n) -> new PortalClient(row.getObject("client_id", UUID.class), row.getString("client_name"),
					row.getString("organization_name")))
			.list());
	}

	record CreatedInvite(UUID inviteId, String token, OffsetDateTime expiresAt) {
	}

	record PortalClient(UUID clientId, String clientName, String organizationName) {
	}

	private static NotFoundException notFound() {
		return new NotFoundException("Not found.");
	}

}
