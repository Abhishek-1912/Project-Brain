package com.projectbrain.agent;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.projectbrain.agent.AgentController.AgentPatch;
import com.projectbrain.agent.AgentController.AgentVersionInput;
import com.projectbrain.agent.AgentController.AgentView;
import com.projectbrain.agent.AgentController.CreateAgent;
import com.projectbrain.agent.AgentStore.Setup;
import com.projectbrain.agent.api.AgentDefinition;
import com.projectbrain.agent.api.AgentVersion;
import com.projectbrain.agent.api.ModelPricing;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.NotFoundException;
import com.projectbrain.shared.web.UnprocessableException;
import com.projectbrain.team.api.JobRoleLookup;
import org.springframework.stereotype.Service;

/** Owners and Admins manage agent setups. Agents are never deleted, only deactivated, so old runs keep their history. */
@Service
class AgentService {

	private static final String ENTITY_TYPE = "AGENT";

	private final OrgTx orgTx;

	private final AgentStore store;

	private final JobRoleLookup jobRoles;

	private final ModelPricing models;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	AgentService(OrgTx orgTx, AgentStore store, JobRoleLookup jobRoles, ModelPricing models,
			CurrentUserProvider currentUser, AuditLog auditLog) {
		this.orgTx = orgTx;
		this.store = store;
		this.jobRoles = jobRoles;
		this.models = models;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
	}

	List<AgentView> list(UUID orgId) {
		return orgTx.inOrg(orgId, Permission.VIEW,
				() -> store.list(orgId).stream().map(agent -> view(orgId, agent)).toList());
	}

	List<AgentVersion> versions(UUID orgId, UUID agentId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> {
			require(store.find(orgId, agentId));
			return store.versions(orgId, agentId);
		});
	}

	AgentView create(UUID orgId, CreateAgent request) {
		UUID actor = currentUser.get().id();
		// Owners and Admins, who also manage projects.
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			if (!request.key().matches(AgentCatalog.CUSTOM_KEY_PATTERN)) {
				throw new UnprocessableException(
						"A custom agent key is CUSTOM_ followed by 1 to 40 capital letters, digits or underscores.");
			}
			Setup setup = validate(request.version());
			jobRoles.requireActive(orgId, request.approverJobRoleId());
			UUID id = UUID.randomUUID();
			if (!store.insertDefinition(id, orgId, request.key(), request.name().strip(),
					description(request.description()), request.approverJobRoleId(), false, actor)) {
				throw new ConflictException("An agent with this key already exists.");
			}
			AgentVersion version = store.addVersion(orgId, id, setup, actor);
			auditLog.record(orgId, "AGENT_CREATED", ENTITY_TYPE, id, metadata(version, "key", request.key()));
			return view(orgId, require(store.find(orgId, id)));
		});
	}

	AgentVersion addVersion(UUID orgId, UUID agentId, AgentVersionInput input) {
		UUID actor = currentUser.get().id();
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			AgentDefinition agent = require(store.lock(orgId, agentId));
			AgentVersion version = store.addVersion(orgId, agentId, validate(input), actor);
			auditLog.record(orgId, "AGENT_VERSION_CREATED", ENTITY_TYPE, agentId,
					metadata(version, "key", agent.key()));
			return version;
		});
	}

	AgentView update(UUID orgId, UUID agentId, AgentPatch patch) {
		return orgTx.inOrg(orgId, Permission.MANAGE_PROJECTS, () -> {
			AgentDefinition old = require(store.lock(orgId, agentId));
			if (patch.approverJobRoleId() != null) {
				jobRoles.requireActive(orgId, patch.approverJobRoleId());
			}
			AgentDefinition changed = new AgentDefinition(old.id(), old.key(),
					patch.name() == null ? old.name() : patch.name().strip(),
					patch.description() == null ? old.description() : description(patch.description()),
					patch.approverJobRoleId() == null ? old.approverJobRoleId() : patch.approverJobRoleId(),
					old.isStandard(), patch.active() == null ? old.active() : patch.active(), old.currentVersionId());
			if (!changed.equals(old)) {
				store.update(orgId, changed);
				auditLog.record(orgId, "AGENT_UPDATED", ENTITY_TYPE, agentId,
						Map.of("changed", changedFields(old, changed), "active", changed.active()));
			}
			return view(orgId, changed);
		});
	}

	private Setup validate(AgentVersionInput input) {
		List<String> tools = input.allowedTools().stream().distinct().toList();
		if (!AgentCatalog.TOOLS.containsAll(tools)) {
			throw new UnprocessableException("Agents may only use these tools: "
					+ String.join(", ", AgentCatalog.TOOLS) + ".");
		}
		if (models.find(input.provider(), input.model()).isEmpty()) {
			throw new UnprocessableException("Choose a model from the model list.");
		}
		List<String> kinds = input.outputKinds() == null ? List.of(input.outputKind())
				: input.outputKinds().stream().distinct().toList();
		if (!kinds.contains(input.outputKind())) {
			throw new UnprocessableException("The default output kind must be one of the agent's output kinds.");
		}
		return new Setup(input.rolePrompt().strip(), input.playbook() == null ? "" : input.playbook().strip(), tools,
				input.provider(), input.model(),
				input.maxTokensPerRun() == null ? AgentCatalog.DEFAULT_MAX_TOKENS : input.maxTokensPerRun(),
				input.maxCostUsdPerRun() == null ? new BigDecimal(AgentCatalog.DEFAULT_MAX_COST_USD)
						: input.maxCostUsdPerRun(),
				input.maxSteps() == null ? AgentCatalog.DEFAULT_MAX_STEPS : input.maxSteps(), input.outputKind(), kinds);
	}

	private AgentView view(UUID orgId, AgentDefinition agent) {
		return new AgentView(agent.id(), agent.key(), agent.name(), agent.description(), agent.approverJobRoleId(),
				agent.isStandard(), agent.active(),
				agent.currentVersionId() == null ? null : store.version(orgId, agent.currentVersionId()).orElseThrow());
	}

	private static AgentDefinition require(java.util.Optional<AgentDefinition> agent) {
		return agent.orElseThrow(() -> new NotFoundException("Agent not found."));
	}

	private static String description(String value) {
		return value == null ? "" : value.strip();
	}

	/** Never includes the role prompt or playbook. */
	private static Map<String, Object> metadata(AgentVersion version, String name, String value) {
		return Map.of(name, value, "version", version.version(), "provider", version.provider(), "model",
				version.model(), "outputKind", version.outputKind(), "outputKinds", version.outputKinds(), "allowedTools", version.allowedTools());
	}

	private static List<String> changedFields(AgentDefinition old, AgentDefinition changed) {
		List<String> fields = new ArrayList<>();
		if (!old.name().equals(changed.name())) {
			fields.add("name");
		}
		if (!old.description().equals(changed.description())) {
			fields.add("description");
		}
		if (!old.approverJobRoleId().equals(changed.approverJobRoleId())) {
			fields.add("approverJobRoleId");
		}
		if (old.active() != changed.active()) {
			fields.add("active");
		}
		return fields;
	}

}
