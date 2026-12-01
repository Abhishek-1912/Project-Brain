package com.projectbrain.agent;

import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.AgentAiClient.ReleaseNoteItem;
import com.projectbrain.agent.AgentAiClient.ReleaseNotes;
import com.projectbrain.agent.AgentAiClient.ReleaseNotesRequest;
import com.projectbrain.agent.api.AgentDefinition;
import com.projectbrain.agent.api.AgentVersion;
import com.projectbrain.agent.api.ModelPricing;
import com.projectbrain.agent.api.ReleaseNotesWriter;
import com.projectbrain.agent.api.SpendGuard;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.BadGatewayException;
import com.projectbrain.shared.web.UnprocessableException;
import org.springframework.stereotype.Service;

/** One model call for a release's notes. No transaction is held during the call. */
@Service
class ReleaseNotesService implements ReleaseNotesWriter {

	private static final int MAX_ITEMS = 500;

	private static final int MAX_TITLE = 200;

	private static final int MAX_SUMMARY = 500;

	private final OrgTx orgTx;

	private final AgentRunStore runs;

	private final AgentStore agents;

	private final SpendGuard spend;

	private final ModelPricing models;

	private final AgentAiClient ai;

	private final CurrentUserProvider currentUser;

	ReleaseNotesService(OrgTx orgTx, AgentRunStore runs, AgentStore agents, SpendGuard spend, ModelPricing models,
			AgentAiClient ai, CurrentUserProvider currentUser) {
		this.orgTx = orgTx;
		this.runs = runs;
		this.agents = agents;
		this.spend = spend;
		this.models = models;
		this.ai = ai;
		this.currentUser = currentUser;
	}

	@Override
	public String improve(UUID orgId, UUID projectId, String releaseName, String draft, List<Item> items) {
		UUID actor = currentUser.get().id();
		UUID runId = UUID.randomUUID();
		AgentVersion version = orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			AgentDefinition agent = agents.activeByKey(orgId, "PROJECT_MANAGER")
				.orElseThrow(() -> new UnprocessableException("Add an active PM agent first."));
			AgentVersion current = agents.version(orgId, agent.currentVersionId()).orElseThrow();
			if (models.find(current.provider(), current.model()).isEmpty()) {
				throw new UnprocessableException(
						"This agent's model is no longer available. Edit the agent to choose one.");
			}
			spend.requireAvailable(orgId);
			runs.insertReleaseNotes(runId, orgId, projectId, actor, current.provider(), current.model());
			return current;
		});
		try {
			ReleaseNotes answer = ai.releaseNotes(new ReleaseNotesRequest(version.provider(), version.model(),
					releaseName, draft,
					items.stream()
						.limit(MAX_ITEMS)
						.map(item -> new ReleaseNoteItem(cut(item.title(), MAX_TITLE), cut(item.summary(), MAX_SUMMARY)))
						.toList()));
			finish(orgId, runId, actor, null, answer.usage());
			return answer.notes();
		}
		catch (AgentAiException ex) {
			finish(orgId, runId, actor, ex.code(), ex.usage());
			throw new BadGatewayException("The notes could not be improved. Try again.");
		}
		catch (RuntimeException ex) {
			finish(orgId, runId, actor, "INTERNAL_ERROR", null);
			throw ex;
		}
	}

	private void finish(UUID orgId, UUID runId, UUID actor, String errorCode, AgentAiClient.Usage usage) {
		// Recorded even if the person lost access meanwhile, because the call was paid for.
		orgTx.withOrgContext(actor, orgId, () -> {
			runs.finishDraft(orgId, runId, errorCode, usage);
			return null;
		});
	}

	private static String cut(String value, int length) {
		if (value == null) {
			return "";
		}
		return value.length() <= length ? value : value.substring(0, length);
	}

}
