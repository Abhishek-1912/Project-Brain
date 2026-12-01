package com.projectbrain.portal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;

import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;

/** PortalTx never sets the organization, so a portal transaction reads nothing from the organization's tables. */
class PortalIsolationTest extends CrmApiTestBase {

	private static final List<String> INTERNAL = List.of("tasks", "projects", "releases", "story_drafts", "ai_runs",
			"audit_events", "leads", "clients", "contacts", "client_projects", "organization_members", "job_roles");

	@Autowired
	private PortalTx portalTx;

	@Autowired
	private JdbcClient jdbc;

	@AfterEach
	void signOut() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void aPortalTransactionReadsNoInternalRows() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		UUID project = seedProject(o.id(), o.owner(), "ACTIVE");
		linkProject(o, client, project);
		execute("INSERT INTO brain.tasks (id, organization_id, project_id, title, status, created_by) "
				+ "VALUES (?, ?, ?, 'Internal task', 'TODO', ?)", UUID.randomUUID(), o.id(), project, o.owner());
		seedSignedOffRelease(o, project, "v1");
		execute("INSERT INTO brain.leads (id, organization_id, company_name, status, created_by) "
				+ "VALUES (?, ?, 'Lead', 'NEW', ?)", UUID.randomUUID(), o.id(), o.owner());
		execute("INSERT INTO brain.audit_events (id, organization_id, actor_id, action, entity_type, entity_id) "
				+ "VALUES (?, ?, ?, 'TEST', 'TEST', ?)", UUID.randomUUID(), o.id(), o.owner(), project);
		seedScope(o, client, project, 1, "SENT", "[]");
		UUID person = seedPortalUser(o, client, "Asha");

		signIn(person);
		for (String table : INTERNAL) {
			long rows = portalTx.inClient(client,
					() -> jdbc.sql("SELECT count(*) FROM brain." + table).query(Long.class).single());
			assertThat(rows).as(table).isZero();
		}
		assertThat(portalTx.inClient(client,
				() -> jdbc.sql("SELECT count(*) FROM brain.scope_versions").query(Long.class).single()))
			.isEqualTo(1);
		assertThat(portalTx.inClient(client,
				() -> jdbc.sql("SELECT current_setting('app.current_org_id', true)").query(String.class).single()))
			.isEmpty();
	}

	@Test
	void onlyAClientUserOfAnActiveClientGetsIn() throws Exception {
		Org o = org();
		UUID acme = seedClient(o, "Acme");
		UUID globex = seedClient(o, "Globex");
		UUID asha = seedPortalUser(o, acme, "Asha");

		signIn(asha);
		assertThat(portalTx.inClient(acme, () -> true)).isTrue();
		assertThatThrownBy(() -> portalTx.inClient(globex, () -> true)).isInstanceOf(NotFoundException.class)
			.hasMessage("Not found.");
		assertThatThrownBy(() -> portalTx.inClient(UUID.randomUUID(), () -> true))
			.isInstanceOf(NotFoundException.class);

		signIn(o.owner());
		assertThatThrownBy(() -> portalTx.inClient(acme, () -> true)).isInstanceOf(NotFoundException.class);

		signIn(asha);
		execute("UPDATE brain.clients SET status = 'ARCHIVED' WHERE id = ?", acme);
		assertThatThrownBy(() -> portalTx.inClient(acme, () -> true)).isInstanceOf(NotFoundException.class);
		execute("UPDATE brain.clients SET status = 'ACTIVE' WHERE id = ?", acme);
		assertThat(portalTx.inClient(acme, () -> true)).isTrue();

		addMember(o.id(), asha, "MEMBER");
		assertThatThrownBy(() -> portalTx.inClient(acme, () -> true)).isInstanceOf(NotFoundException.class);
		execute("DELETE FROM brain.organization_members WHERE user_id = ?", asha);
		assertThat(portalTx.inClient(acme, () -> true)).isTrue();

		execute("DELETE FROM brain.client_users WHERE user_id = ?", asha);
		assertThatThrownBy(() -> portalTx.inClient(acme, () -> true)).isInstanceOf(NotFoundException.class);
	}

	private static void signIn(UUID user) {
		Jwt jwt = Jwt.withTokenValue("test").header("alg", "none").subject(user.toString())
			.claim("email", emailOf(user)).build();
		SecurityContextHolder.getContext().setAuthentication(new JwtAuthenticationToken(jwt));
	}

}
