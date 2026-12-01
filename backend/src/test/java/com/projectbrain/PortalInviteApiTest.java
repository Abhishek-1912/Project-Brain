package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.UUID;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;

class PortalInviteApiTest extends CrmApiTestBase {

	private static final String ACCEPT = "/api/v1/portal/invites/accept";

	private static final String MY_CLIENTS = "/api/v1/portal/clients";

	@Test
	void anInviteNeedsAnEmailAndReturnsItsTokenOnce() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID noEmail = seedContact(o, client, "Ravi", null);
		post(o.owner(), o.path("/contacts/" + noEmail + "/portal-invites"), Map.of())
			.andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Add an email address to invite this contact."));
		UUID contact = seedContact(o, client, "Asha", "asha@example.test");
		post(o.member(), o.path("/contacts/" + contact + "/portal-invites"), Map.of()).andExpect(status().isForbidden());
		String token = invite(o, o.admin(), contact);
		assertThat(token).matches("[A-Za-z0-9_-]{43}");
		assertThat(countRows("SELECT count(*) FROM brain.client_portal_invites WHERE token_hash = ?", sha256(token)))
			.isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.client_portal_invites WHERE token_hash = ?", token)).isZero();
		assertThat(audits(o, "PORTAL_INVITE_CREATED")).isEqualTo(1);
		assertThat(auditsMentioning(o, token)).isZero();
		assertThat(auditsMentioning(o, "asha@")).isZero();
		get(o.owner(), o.path("/clients/" + client + "/portal-access")).andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)))
			.andExpect(jsonPath("$[?(@.contactId == '" + contact + "')].state").value("INVITED"))
			.andExpect(jsonPath("$[?(@.contactId == '" + noEmail + "')].state").value("NONE"))
			.andExpect(jsonPath("$[0].token").doesNotExist());
	}

	@Test
	void theInvitedPersonAcceptsAndSeesTheClient() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID person = seedProfile();
		UUID contact = seedContact(o, client, "Asha", emailOf(person));
		String token = invite(o, o.owner(), contact);

		post(person, ACCEPT, Map.of("token", token)).andExpect(status().isOk())
			.andExpect(jsonPath("$.clientId").value(client.toString()));
		get(person, MY_CLIENTS).andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].clientName").value("Acme"))
			.andExpect(jsonPath("$[0].organizationName").value("Seeded"));
		assertThat(countRows("SELECT count(*) FROM brain.organization_members WHERE user_id = ?", person)).isZero();
		assertThat(audits(o, "PORTAL_INVITE_ACCEPTED")).isEqualTo(1);
		get(o.owner(), o.path("/clients/" + client + "/portal-access"))
			.andExpect(jsonPath("$[0].state").value("ACTIVE"));
		post(person, ACCEPT, Map.of("token", token)).andExpect(status().isNotFound());
	}

	@Test
	void everyBadInviteGivesTheSameNotFound() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID person = seedProfile();
		UUID stranger = seedProfile();
		UUID contact = seedContact(o, client, "Asha", emailOf(person));

		String token = invite(o, o.owner(), contact);
		notFound(stranger, token);
		notFound(person, "unknown-token");
		notFound(person, "x".repeat(500));

		String replaced = token;
		String current = invite(o, o.owner(), contact);
		notFound(person, replaced);

		execute("UPDATE brain.client_portal_invites SET expires_at = now() - interval '1 minute' WHERE token_hash = ?",
				sha256(current));
		notFound(person, current);

		String cancelled = invite(o, o.owner(), contact);
		String inviteId = JsonPath.read(get(o.owner(), o.path("/clients/" + client + "/portal-access")).andReturn()
			.getResponse()
			.getContentAsString(), "$[0].inviteId");
		post(o.owner(), o.path("/portal-invites/" + inviteId + "/cancel"), Map.of()).andExpect(status().isNoContent());
		notFound(person, cancelled);
		assertThat(audits(o, "PORTAL_INVITE_CANCELLED")).isEqualTo(1);
	}

	@Test
	void changingTheContactsEmailCancelsThePendingInvite() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID person = seedProfile();
		UUID contact = seedContact(o, client, "Asha", emailOf(person));
		String token = invite(o, o.owner(), contact);
		patch(o.owner(), o.path("/contacts/" + contact), Map.of("name", "Asha", "email", "new@example.test",
				"version", 0))
			.andExpect(status().isOk());
		notFound(person, token);
	}

	@Test
	void removingAccessEndsItAndIsAudited() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID person = seedProfile();
		UUID contact = seedContact(o, client, "Asha", emailOf(person));
		post(person, ACCEPT, Map.of("token", invite(o, o.owner(), contact))).andExpect(status().isOk());

		delete(o.member(), o.path("/contacts/" + contact + "/portal-access")).andExpect(status().isForbidden());
		delete(o.admin(), o.path("/contacts/" + contact + "/portal-access")).andExpect(status().isNoContent());
		get(person, MY_CLIENTS).andExpect(jsonPath("$", hasSize(0)));
		assertThat(audits(o, "PORTAL_ACCESS_REVOKED")).isEqualTo(1);
		delete(o.admin(), o.path("/contacts/" + contact + "/portal-access")).andExpect(status().isNotFound());
	}

	@Test
	void aTeamMemberCannotBecomeAClientUserOfTheirOwnOrganization() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID contact = seedContact(o, client, "Not really a client", emailOf(o.admin()));
		notFound(o.admin(), invite(o, o.owner(), contact));
		assertThat(countRows("SELECT count(*) FROM brain.client_users WHERE user_id = ?", o.admin())).isZero();
	}

	@Test
	void anArchivedClientIsNotListed() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID person = seedProfile();
		UUID contact = seedContact(o, client, "Asha", emailOf(person));
		post(person, ACCEPT, Map.of("token", invite(o, o.owner(), contact))).andExpect(status().isOk());
		execute("UPDATE brain.clients SET status = 'ARCHIVED' WHERE id = ?", client);
		get(person, MY_CLIENTS).andExpect(jsonPath("$", hasSize(0)));
	}

	private String invite(Org o, UUID by, UUID contact) throws Exception {
		String body = post(by, o.path("/contacts/" + contact + "/portal-invites"), Map.of())
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.inviteId").isNotEmpty())
			.andExpect(jsonPath("$.expiresAt").isNotEmpty())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return JsonPath.read(body, "$.token");
	}

	private void notFound(UUID user, String token) throws Exception {
		post(user, ACCEPT, Map.of("token", token)).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.detail").value("Not found."));
	}

	private static String sha256(String value) throws Exception {
		return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
	}

}
