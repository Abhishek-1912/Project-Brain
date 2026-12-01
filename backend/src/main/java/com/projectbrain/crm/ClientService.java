package com.projectbrain.crm;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.crm.ClientStore.ClientSummary;
import com.projectbrain.crm.ClientStore.ClientView;
import com.projectbrain.crm.ClientStore.ContactFields;
import com.projectbrain.crm.ClientStore.ContactView;
import com.projectbrain.crm.ClientStore.ProjectRef;
import com.projectbrain.crm.CrmViews.FollowUpView;
import com.projectbrain.crm.CrmViews.OpportunityView;
import com.projectbrain.crm.api.ClientDirectory.ClientRef;
import com.projectbrain.crm.api.ContactChanged;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.project.api.ProjectLookup;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;

/** Clients, their contacts and the projects done for them. */
@Service
class ClientService {

	static final String NAME_TAKEN = "CLIENT_NAME_TAKEN";

	private static final String UNIQUE_VIOLATION = "23505";

	private final ClientStore clients;

	private final CrmStore crm;

	private final OrgTx orgTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final ProjectLookup projects;

	private final ApplicationEventPublisher events;

	ClientService(ClientStore clients, CrmStore crm, OrgTx orgTx, CurrentUserProvider currentUser, AuditLog auditLog,
			ProjectLookup projects, ApplicationEventPublisher events) {
		this.clients = clients;
		this.crm = crm;
		this.orgTx = orgTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.projects = projects;
		this.events = events;
	}

	List<ClientSummary> list(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> clients.list(orgId));
	}

	ClientDetail get(UUID orgId, UUID clientId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			ClientView client = require(orgId, clientId);
			return new ClientDetail(client, clients.contacts(orgId, clientId), clients.projects(orgId, clientId),
					crm.opportunitiesOfClient(orgId, clientId), crm.followUpsOfClient(orgId, clientId));
		});
	}

	ClientView create(UUID orgId, String name, String notes) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			UUID id = UUID.randomUUID();
			insert(orgId, id, CrmViews.clean(name), CrmViews.clean(notes), null, actor);
			return require(orgId, id);
		});
	}

	/** Must run inside an organization transaction. Refuses a name another client already uses. */
	void insert(UUID orgId, UUID id, String name, String notes, UUID leadId, UUID actor) {
		requireFreeName(orgId, name, null);
		uniquely(() -> clients.insert(orgId, id, name, notes, leadId, actor));
		auditLog.record(orgId, "CLIENT_CREATED", "CLIENT", id, Map.of());
	}

	ClientView update(UUID orgId, UUID clientId, String name, String notes, String status, String billingAddress,
			String taxId, long version) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			ClientView client = clients.lock(orgId, clientId)
				.orElseThrow(() -> new NotFoundException("Client not found."));
			if (client.version() != version) {
				throw new ConflictException("The client was changed by someone else. Reload and try again.");
			}
			String cleanName = CrmViews.clean(name);
			String cleanNotes = CrmViews.clean(notes);
			String cleanAddress = CrmViews.clean(billingAddress);
			String cleanTaxId = CrmViews.clean(taxId);
			requireFreeName(orgId, cleanName, clientId);
			uniquely(() -> clients.update(orgId, clientId, cleanName, cleanNotes, status, cleanAddress, cleanTaxId));
			if (!status.equals(client.status())) {
				auditLog.record(orgId, "ACTIVE".equals(status) ? "CLIENT_RESTORED" : "CLIENT_ARCHIVED", "CLIENT",
						clientId, Map.of());
			}
			if (!cleanName.equals(client.name()) || !Objects.equals(cleanNotes, client.notes())
					|| !Objects.equals(cleanAddress, client.billingAddress()) || !Objects.equals(cleanTaxId, client.taxId())) {
				auditLog.record(orgId, "CLIENT_UPDATED", "CLIENT", clientId, Map.of());
			}
			return require(orgId, clientId);
		});
	}

	ContactView addContact(UUID orgId, UUID clientId, ContactFields fields) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			require(orgId, clientId);
			UUID id = UUID.randomUUID();
			clients.insertContact(orgId, id, clientId, clean(fields));
			auditLog.record(orgId, "CONTACT_CREATED", "CONTACT", id, Map.of("clientId", clientId.toString()));
			return clients.contact(orgId, id).orElseThrow();
		});
	}

	ContactView updateContact(UUID orgId, UUID contactId, ContactFields fields, long version) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			ContactView contact = clients.lockContact(orgId, contactId)
				.orElseThrow(() -> new NotFoundException("Contact not found."));
			if (contact.version() != version) {
				throw new ConflictException("The contact was changed by someone else. Reload and try again.");
			}
			ContactFields clean = clean(fields);
			clients.updateContact(orgId, contactId, clean);
			auditLog.record(orgId, "CONTACT_UPDATED", "CONTACT", contactId,
					Map.of("clientId", contact.clientId().toString()));
			if (!sameEmail(contact.email(), clean.email())) {
				events.publishEvent(new ContactChanged(orgId, contactId, false, true));
			}
			return clients.contact(orgId, contactId).orElseThrow();
		});
	}

	void deleteContact(UUID orgId, UUID contactId) {
		orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			ContactView contact = clients.lockContact(orgId, contactId)
				.orElseThrow(() -> new NotFoundException("Contact not found."));
			events.publishEvent(new ContactChanged(orgId, contactId, true, false));
			clients.deleteContact(orgId, contactId);
			auditLog.record(orgId, "CONTACT_DELETED", "CONTACT", contactId,
					Map.of("clientId", contact.clientId().toString()));
			return null;
		});
	}

	void link(UUID orgId, UUID clientId, UUID projectId) {
		UUID actor = currentUser.get().id();
		orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			require(orgId, clientId);
			projects.requireStatus(orgId, projectId);
			Optional<ClientRef> current = clients.clientOfProject(orgId, projectId);
			if (current.isPresent()) {
				if (current.get().id().equals(clientId)) {
					return null;
				}
				throw new ConflictException("This project already belongs to client " + current.get().name() + ".");
			}
			clients.link(orgId, clientId, projectId, actor);
			auditLog.record(orgId, "CLIENT_PROJECT_LINKED", "CLIENT", clientId,
					Map.of("projectId", projectId.toString()));
			return null;
		});
	}

	void unlink(UUID orgId, UUID clientId, UUID projectId) {
		orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> {
			require(orgId, clientId);
			if (clients.unlink(orgId, clientId, projectId) == 0) {
				throw new NotFoundException("This project is not linked to the client.");
			}
			auditLog.record(orgId, "CLIENT_PROJECT_UNLINKED", "CLIENT", clientId,
					Map.of("projectId", projectId.toString()));
			return null;
		});
	}

	/** Any member who can see the project sees only its client's id and name. */
	Optional<ClientRef> clientOfProject(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			projects.requireStatus(orgId, projectId);
			return clients.clientOfProject(orgId, projectId);
		});
	}

	record ClientDetail(ClientView client, List<ContactView> contacts, List<ProjectRef> projects,
			List<OpportunityView> opportunities, List<FollowUpView> followUps) {
	}

	ClientView require(UUID orgId, UUID clientId) {
		return clients.find(orgId, clientId).orElseThrow(() -> new NotFoundException("Client not found."));
	}

	private void requireFreeName(UUID orgId, String name, UUID exceptId) {
		if (clients.nameTaken(orgId, name, exceptId)) {
			throw nameTaken();
		}
	}

	private static ConflictException nameTaken() {
		return new ConflictException("A client with this name already exists.", NAME_TAKEN);
	}

	private static void uniquely(Runnable write) {
		try {
			write.run();
		}
		catch (DataIntegrityViolationException ex) {
			if (ex.getMostSpecificCause() instanceof SQLException sql && UNIQUE_VIOLATION.equals(sql.getSQLState())) {
				throw nameTaken();
			}
			throw ex;
		}
	}

	private static ContactFields clean(ContactFields f) {
		return new ContactFields(CrmViews.clean(f.name()), CrmViews.email(f.email()), CrmViews.clean(f.phone()),
				CrmViews.clean(f.jobTitle()));
	}

	private static boolean sameEmail(String a, String b) {
		return a == null ? b == null : b != null && a.equalsIgnoreCase(b);
	}

}
