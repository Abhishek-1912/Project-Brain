package com.projectbrain.agent;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.projectbrain.agent.api.AgentDefinition;
import com.projectbrain.agent.api.AgentReader;
import com.projectbrain.agent.api.AgentSummary;
import com.projectbrain.agent.api.AgentVersion;
import com.projectbrain.shared.web.NotFoundException;
import org.springframework.stereotype.Component;

@Component
class AgentReaderAdapter implements AgentReader {

	private final AgentStore store;

	AgentReaderAdapter(AgentStore store) {
		this.store = store;
	}

	@Override
	public List<AgentSummary> activeForJobRole(UUID orgId, UUID jobRoleId) {
		return store.activeForJobRole(orgId, jobRoleId)
			.stream()
			.map(agent -> {
				AgentVersion version = version(orgId, agent.currentVersionId());
				return new AgentSummary(agent.id(), agent.key(), agent.name(), agent.isStandard(), version.outputKind(),
						version.outputKinds(), agent.currentVersionId());
			})
			.toList();
	}

	@Override
	public AgentVersion version(UUID orgId, UUID versionId) {
		return store.version(orgId, versionId).orElseThrow(() -> new NotFoundException("Agent version not found."));
	}

	@Override
	public Optional<AgentDefinition> find(UUID orgId, UUID agentId) {
		return store.find(orgId, agentId);
	}

}
