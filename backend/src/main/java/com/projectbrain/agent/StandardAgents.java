package com.projectbrain.agent;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

import com.projectbrain.agent.AgentStore.Setup;
import com.projectbrain.agent.api.ModelInfo;
import com.projectbrain.agent.api.ModelPricing;
import com.projectbrain.audit.api.AuditLog;
import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.OrganizationInitializer;
import com.projectbrain.team.api.JobRoleLookup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The six agents every organization starts with. Their first prompts and playbooks are version-controlled files, copied
 * into the organization, where the Owner or an Admin can change them.
 */
@Component
@Order(2) // After the default job roles exist.
class StandardAgents implements OrganizationInitializer {

	private static final Logger log = LoggerFactory.getLogger(StandardAgents.class);

	private static final String PROMPT_HEADING = "## Role prompt";

	private static final String PLAYBOOK_HEADING = "## Playbook";

	private static final List<Standard> STANDARD = List.of(
			new Standard("PROJECT_MANAGER", "Project Manager", "project-manager", "TASK_BREAKDOWN", false,
					ModelInfo.Tier.STRONG),
			new Standard("ARCHITECT", "Architect", "architect", "DESIGN_NOTES", false, ModelInfo.Tier.STRONG),
			new Standard("BACKEND", "Backend", "backend", "DRAFT_CODE", true, ModelInfo.Tier.CHEAP),
			new Standard("FRONTEND", "Frontend", "frontend", "DRAFT_CODE", true, ModelInfo.Tier.CHEAP),
			new Standard("QA", "QA", "qa", "TEST_CASES", true, ModelInfo.Tier.CHEAP),
			new Standard("DEVOPS", "DevOps", "devops", "RELEASE_STEPS", true, ModelInfo.Tier.CHEAP));

	private final AgentStore store;

	private final OrgTx orgTx;

	private final JdbcClient jdbc;

	private final JobRoleLookup jobRoles;

	private final CurrentUserProvider currentUser;

	private final AuditLog auditLog;

	private final ModelPricing models;

	private final String provider;

	private final Map<String, Prompt> prompts;

	StandardAgents(AgentStore store, OrgTx orgTx, JdbcClient jdbc, JobRoleLookup jobRoles,
			CurrentUserProvider currentUser, AuditLog auditLog, ModelPricing models,
			@Value("${AI_PROVIDER:gemini}") String provider) {
		this.store = store;
		this.orgTx = orgTx;
		this.jdbc = jdbc;
		this.jobRoles = jobRoles;
		this.currentUser = currentUser;
		this.auditLog = auditLog;
		this.models = models;
		this.provider = provider.strip().toLowerCase(Locale.ROOT);
		this.prompts = STANDARD.stream().collect(Collectors.toMap(Standard::key, standard -> read(standard.file())));
	}

	@Override
	@Transactional(propagation = Propagation.MANDATORY)
	public void initialize(UUID orgId) {
		UUID actor = currentUser.get().id();
		for (Standard standard : STANDARD) {
			jobRoles.findActiveByName(orgId, standard.name()).ifPresent(jobRole -> {
				UUID id = UUID.randomUUID();
				store.insertDefinition(id, orgId, standard.key(), standard.name() + " agent", "", jobRole, true, actor);
				store.addVersion(orgId, id, setup(standard), actor);
			});
		}
	}

	@EventListener(ApplicationReadyEvent.class)
	void onStartup() {
		int upgraded = upgradePlaceholders();
		if (upgraded > 0) {
			log.info("Set up the prompts of {} standard agents", upgraded);
		}
	}

	/**
	 * Gives agents that the migration created their real setup, as version 2. An agent someone has already changed is
	 * left alone. One failure does not stop the server or the other agents.
	 */
	int upgradePlaceholders() {
		List<Placeholder> placeholders = jdbc
			.sql("SELECT org_id, agent_id, agent_key, created_by FROM brain.placeholder_agents()")
			.query((row, rowNumber) -> new Placeholder(row.getObject("org_id", UUID.class),
					row.getObject("agent_id", UUID.class), row.getString("agent_key"),
					row.getObject("created_by", UUID.class)))
			.list();
		int upgraded = 0;
		for (Placeholder placeholder : placeholders) {
			try {
				upgraded += upgrade(placeholder) ? 1 : 0;
			}
			catch (RuntimeException ex) {
				log.error("Could not set up agent {}: {}", placeholder.agentId(), ex.getClass().getSimpleName());
			}
		}
		return upgraded;
	}

	private boolean upgrade(Placeholder placeholder) {
		Standard standard = STANDARD.stream()
			.filter(candidate -> candidate.key().equals(placeholder.key()))
			.findFirst()
			.orElseThrow();
		return orgTx.forMaintenance(placeholder.createdBy(), placeholder.orgId(), () -> {
			boolean unchanged = store.lock(placeholder.orgId(), placeholder.agentId())
				.flatMap(agent -> store.version(placeholder.orgId(), agent.currentVersionId()))
				.filter(version -> version.version() == 1)
				.isPresent();
			if (!unchanged) {
				return false;
			}
			store.addVersion(placeholder.orgId(), placeholder.agentId(), setup(standard), placeholder.createdBy());
			auditLog.recordAs(placeholder.createdBy(), placeholder.orgId(), "AGENT_VERSION_CREATED", "AGENT",
					placeholder.agentId(), Map.of("version", 2, "source", "STANDARD_SETUP"));
			return true;
		});
	}

	private Setup setup(Standard standard) {
		Prompt prompt = prompts.get(standard.key());
		ModelInfo model = defaultModel(standard.tier());
		return new Setup(prompt.rolePrompt(), prompt.playbook(), AgentCatalog.TOOLS, model.provider(), model.model(),
				AgentCatalog.DEFAULT_MAX_TOKENS, new BigDecimal(AgentCatalog.DEFAULT_MAX_COST_USD),
				AgentCatalog.DEFAULT_MAX_STEPS, standard.outputKind(), standard.outputKinds());
	}

	/** The configured provider's model for this tier, or any model of the tier when that provider has none listed. */
	ModelInfo defaultModel(ModelInfo.Tier tier) {
		List<ModelInfo> ofTier = models.all().stream().filter(model -> model.tier() == tier).toList();
		return ofTier.stream()
			.filter(model -> model.provider().equals(provider))
			.findFirst()
			.or(() -> ofTier.stream().findFirst())
			.or(() -> models.all().stream().findFirst())
			.orElseThrow(() -> new IllegalStateException("No AI models are configured."));
	}

	private static Prompt read(String file) {
		String text;
		try {
			text = new ClassPathResource("agents/" + file + ".md").getContentAsString(StandardCharsets.UTF_8);
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
		int prompt = text.indexOf(PROMPT_HEADING);
		int playbook = text.indexOf(PLAYBOOK_HEADING);
		if (prompt < 0 || playbook < prompt) {
			throw new IllegalStateException("agents/" + file + ".md needs a role prompt and a playbook.");
		}
		return new Prompt(text.substring(prompt + PROMPT_HEADING.length(), playbook).strip(),
				text.substring(playbook + PLAYBOOK_HEADING.length()).strip());
	}

	/** Coding agents can also open pull requests. */
	private record Standard(String key, String name, String file, String outputKind, boolean codes,
			ModelInfo.Tier tier) {

		List<String> outputKinds() {
			return codes ? List.of(outputKind, "CODE_CHANGE") : List.of(outputKind);
		}

	}

	private record Prompt(String rolePrompt, String playbook) {
	}

	private record Placeholder(UUID orgId, UUID agentId, String key, UUID createdBy) {
	}

}
