package com.projectbrain.portal;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.crm.api.ClientDirectory;
import com.projectbrain.crm.api.ClientDirectory.ClientRef;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.portal.PortalViews.ReleaseAcceptanceView;
import com.projectbrain.quality.api.Releases;
import com.projectbrain.quality.api.Releases.ReleaseCopy;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.plans.api.OrganizationAccess;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/** The Owner sends a signed-off release to the client; a client contact accepts it or reports a problem, once. */
@Service
class ReleaseAcceptanceService {

	private static final String SELECT = """
			SELECT id, release_name, release_notes, signed_off_at, status, sent_at, decided_by_name, decided_at,
			    decision_comment
			FROM brain.release_acceptances
			""";

	private final Releases releases;

	private final ClientDirectory clients;

	private final OrgTx orgTx;

	private final PortalTx portalTx;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final JdbcClient jdbc;

	private final OrganizationAccess orgAccess;

	ReleaseAcceptanceService(Releases releases, ClientDirectory clients, OrgTx orgTx, PortalTx portalTx,
			CurrentUserProvider currentUser, AuditLog auditLog, JdbcClient jdbc, OrganizationAccess orgAccess) {
		this.releases = releases;
		this.clients = clients;
		this.orgTx = orgTx;
		this.portalTx = portalTx;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.jdbc = jdbc;
		this.orgAccess = orgAccess;
	}

	Optional<ReleaseAcceptanceView> get(UUID orgId, UUID releaseId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			releases.release(orgId, releaseId).orElseThrow(() -> new NotFoundException("Release not found."));
			return byRelease(orgId, releaseId);
		});
	}

	/** Copies the release's name, notes and sign-off time, so later changes never reach the client. */
	ReleaseAcceptanceView send(UUID orgId, UUID releaseId) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.SIGN_OFF_RELEASES, () -> {
			ReleaseCopy release = releases.release(orgId, releaseId)
				.orElseThrow(() -> new NotFoundException("Release not found."));
			ClientRef client = clients.clientOfProject(orgId, release.projectId())
				.filter(ClientRef::active)
				.orElseThrow(() -> new ConflictException("Link this project to a client first."));
			if (release.signedOffAt() == null) {
				throw new ConflictException("Sign off this release first.");
			}
			if (byRelease(orgId, releaseId).isPresent()) {
				throw new ConflictException("This release was already sent to the client.");
			}
			jdbc.sql("""
					INSERT INTO brain.release_acceptances (id, organization_id, client_id, project_id, release_id,
					    release_name, release_notes, signed_off_at, status, sent_by)
					VALUES (:id, :orgId, :clientId, :projectId, :releaseId, :name, :notes, :signedOffAt, 'PENDING', :by)
					""")
				.param("id", UUID.randomUUID())
				.param("orgId", orgId)
				.param("clientId", client.id())
				.param("projectId", release.projectId())
				.param("releaseId", releaseId)
				.param("name", release.name())
				.param("notes", release.notes())
				.param("signedOffAt", release.signedOffAt())
				.param("by", actor)
				.update();
			auditLog.record(orgId, "RELEASE_SENT_TO_CLIENT", "RELEASE", releaseId,
					Map.of("projectId", release.projectId().toString(), "clientId", client.id().toString()));
			return byRelease(orgId, releaseId).orElseThrow();
		});
	}

	ReleaseAcceptanceView decide(UUID clientId, UUID acceptanceId, boolean accept, String comment) {
		String note = comment == null ? null : comment.strip();
		if (!accept && (note == null || note.isEmpty())) {
			throw new UnprocessableException("Describe the problem.");
		}
		return portalTx.inClient(clientId, () -> {
			orgAccess.requirePortalWritable();
			String result = jdbc.sql("SELECT brain.portal_decide_release(:id, :accept, :comment)")
				.param("id", acceptanceId)
				.param("accept", accept)
				.param("comment", note)
				.query(String.class)
				.single();
			switch (result) {
				case "OK" -> {
				}
				case "DECIDED" -> throw new ConflictException("This release was already decided.");
				default -> throw new NotFoundException("Not found.");
			}
			return jdbc.sql(SELECT + " WHERE id = :id")
				.param("id", acceptanceId)
				.query((row, n) -> PortalReadStore.acceptance(row))
				.single();
		});
	}

	/** Scope and contract changes asked for, release problems and online payments in the last 30 days, newest first. No comment text. */
	List<ClientDecision> recentProblems(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.MANAGE_CRM, () -> jdbc.sql("""
				SELECT 'SCOPE_CHANGES' AS type, sv.project_id, p.name AS project_name, c.name AS client_name,
				    'Scope version ' || sv.number AS title, sv.decided_at
				FROM brain.scope_versions sv
				JOIN brain.projects p ON p.organization_id = sv.organization_id AND p.id = sv.project_id
				JOIN brain.clients c ON c.organization_id = sv.organization_id AND c.id = sv.client_id
				WHERE sv.organization_id = :orgId AND sv.status = 'CHANGES_REQUESTED'
				  AND sv.decided_at > now() - interval '30 days'
				UNION ALL
				SELECT 'RELEASE_PROBLEM', ra.project_id, p.name, c.name, ra.release_name, ra.decided_at
				FROM brain.release_acceptances ra
				JOIN brain.projects p ON p.organization_id = ra.organization_id AND p.id = ra.project_id
				JOIN brain.clients c ON c.organization_id = ra.organization_id AND c.id = ra.client_id
				WHERE ra.organization_id = :orgId AND ra.status = 'PROBLEM_REPORTED'
				  AND ra.decided_at > now() - interval '30 days'
				UNION ALL
				SELECT 'CONTRACT_CHANGES', ct.project_id, p.name, c.name, 'Contract ' || ct.number, ct.decided_at
				FROM brain.contracts ct
				JOIN brain.projects p ON p.organization_id = ct.organization_id AND p.id = ct.project_id
				JOIN brain.clients c ON c.organization_id = ct.organization_id AND c.id = ct.client_id
				WHERE ct.organization_id = :orgId AND ct.status = 'CHANGES_REQUESTED'
				  AND ct.decided_at > now() - interval '30 days'
				UNION ALL
				SELECT 'ONLINE_PAYMENT', i.project_id, p.name, c.name, 'Online payment for ' || i.number, pm.created_at
				FROM brain.payments pm
				JOIN brain.invoices i ON i.organization_id = pm.organization_id AND i.id = pm.invoice_id
				JOIN brain.projects p ON p.organization_id = i.organization_id AND p.id = i.project_id
				JOIN brain.clients c ON c.organization_id = i.organization_id AND c.id = i.client_id
				WHERE pm.organization_id = :orgId AND pm.method = 'GATEWAY'
				  AND pm.created_at > now() - interval '30 days'
				ORDER BY decided_at DESC LIMIT 100
				""")
			.param("orgId", orgId)
			.query((row, n) -> new ClientDecision(row.getString("type"), row.getObject("project_id", UUID.class),
					row.getString("project_name"), row.getString("client_name"), row.getString("title"),
					row.getObject("decided_at", OffsetDateTime.class)))
			.list());
	}

	record ClientDecision(String type, UUID projectId, String projectName, String clientName, String title,
			OffsetDateTime decidedAt) {
	}

	private Optional<ReleaseAcceptanceView> byRelease(UUID orgId, UUID releaseId) {
		return jdbc.sql(SELECT + " WHERE organization_id = :orgId AND release_id = :releaseId")
			.param("orgId", orgId)
			.param("releaseId", releaseId)
			.query((row, n) -> PortalReadStore.acceptance(row))
			.optional();
	}

}
