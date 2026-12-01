package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.crm.api.ContactChanged;
import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;

@RecordApplicationEvents
class ClientApiTest extends CrmApiTestBase {

	@Autowired
	private ApplicationEvents events;

	@Test
	void clientNamesAreUniqueIgnoringCase() throws Exception {
		Org o = org();
		post(o.member(), o.path("/clients"), Map.of("name", "Acme")).andExpect(status().isForbidden());
		post(o.admin(), o.path("/clients"), Map.of("name", " Acme ")).andExpect(status().isCreated())
			.andExpect(jsonPath("$.name").value("Acme"))
			.andExpect(jsonPath("$.status").value("ACTIVE"));
		post(o.owner(), o.path("/clients"), Map.of("name", "ACME")).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("CLIENT_NAME_TAKEN"))
			.andExpect(jsonPath("$.detail").value("A client with this name already exists."));
		get(o.owner(), o.path("/clients")).andExpect(jsonPath("$", hasSize(1)));
		get(o.viewer(), o.path("/clients")).andExpect(status().isForbidden());
		assertThat(audits(o, "CLIENT_CREATED")).isEqualTo(1);
	}

	@Test
	void archivingAndRestoringAreAudited() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		patch(o.owner(), o.path("/clients/" + client), edit("Acme", "ARCHIVED", 0)).andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ARCHIVED"));
		patch(o.owner(), o.path("/clients/" + client), edit("Acme", "ACTIVE", 1)).andExpect(status().isOk());
		patch(o.owner(), o.path("/clients/" + client), edit("Acme Ltd", "ACTIVE", 1)).andExpect(status().isConflict());
		patch(o.owner(), o.path("/clients/" + client), edit("Acme Ltd", "ACTIVE", 2)).andExpect(status().isOk());
		assertThat(audits(o, "CLIENT_ARCHIVED")).isEqualTo(1);
		assertThat(audits(o, "CLIENT_RESTORED")).isEqualTo(1);
		assertThat(audits(o, "CLIENT_UPDATED")).isEqualTo(1);
	}

	@Test
	void contactsAreAddedEditedAndRemoved() throws Exception {
		Org o = org();
		UUID client = seedClient(o, "Acme");
		String contact = idOf(post(o.admin(), o.path("/clients/" + client + "/contacts"),
				Map.of("name", "Asha", "email", "asha@example.test", "jobTitle", "CTO"))
			.andExpect(status().isCreated()));
		post(o.admin(), o.path("/clients/" + client + "/contacts"), Map.of("name", "Bad", "email", "nope"))
			.andExpect(status().isUnprocessableContent());
		patch(o.owner(), o.path("/contacts/" + contact),
				Map.of("name", "Asha R", "email", "asha@example.test", "version", 0))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.name").value("Asha R"));
		assertThat(changes(true, false)).isZero();
		assertThat(changes(false, true)).isZero();

		patch(o.owner(), o.path("/contacts/" + contact),
				Map.of("name", "Asha R", "email", "asha.r@example.test", "version", 1))
			.andExpect(status().isOk());
		assertThat(changes(false, true)).isEqualTo(1);

		get(o.owner(), o.path("/clients/" + client)).andExpect(jsonPath("$.contacts", hasSize(1)))
			.andExpect(jsonPath("$.client.name").value("Acme"));
		delete(o.member(), o.path("/contacts/" + contact)).andExpect(status().isForbidden());
		delete(o.owner(), o.path("/contacts/" + contact)).andExpect(status().isNoContent());
		assertThat(changes(true, false)).isEqualTo(1);
		get(o.owner(), o.path("/clients/" + client)).andExpect(jsonPath("$.contacts", hasSize(0)));
		assertThat(audits(o, "CONTACT_CREATED")).isEqualTo(1);
		assertThat(audits(o, "CONTACT_UPDATED")).isEqualTo(2);
		assertThat(audits(o, "CONTACT_DELETED")).isEqualTo(1);
		assertThat(auditsMentioning(o, "asha")).isZero();
	}

	private long changes(boolean deleted, boolean emailChanged) {
		List<ContactChanged> changes = events.stream(ContactChanged.class).toList();
		return changes.stream().filter(c -> c.deleted() == deleted && c.emailChanged() == emailChanged).count();
	}

	private static Map<String, Object> edit(String name, String status, long version) {
		Map<String, Object> body = new HashMap<>();
		body.put("name", name);
		body.put("status", status);
		body.put("version", version);
		return body;
	}

}
