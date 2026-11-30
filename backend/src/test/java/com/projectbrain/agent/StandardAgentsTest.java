package com.projectbrain.agent;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;

/** Organizations that existed before Phase 6 start with placeholder prompts from the migration. */
@SpringBootTest
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"AI_PROVIDER=gemini" })
class StandardAgentsTest extends TeamApiTestBase {

	@Autowired
	private StandardAgents standardAgents;

	@Test
	void placeholderIsReplacedByTheRepositoryPromptAsVersionTwo() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID agent = placeholder(org, owner, "ARCHITECT", "Architect");

		standardAgents.upgradePlaceholders();
		standardAgents.upgradePlaceholders();

		assertThat(countRows("SELECT count(*) FROM brain.agent_definition_versions WHERE agent_id = ?", agent))
			.isEqualTo(2);
		assertThat(countRows("""
				SELECT count(*) FROM brain.agent_definitions d
				JOIN brain.agent_definition_versions v ON v.id = d.current_version_id
				WHERE d.id = ? AND v.version = 2 AND v.provider = 'gemini' AND v.model = 'gemini-3.8-flash'
				  AND v.role_prompt LIKE '%Architect agent%' AND v.role_prompt NOT LIKE '%std-1%'
				  AND v.output_kind = 'DESIGN_NOTES' AND cardinality(v.allowed_tools) = 7
				""", agent)).isEqualTo(1);
	}

	@Test
	void anEditedStandardAgentIsLeftAlone() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID agent = placeholder(org, owner, "QA", "QA");
		UUID edited = UUID.randomUUID();
		execute("""
				INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt,
				    allowed_tools, provider, model, output_kind, created_by)
				VALUES (?, ?, ?, 2, 'My own prompt', ARRAY['list_tasks'], 'groq', 'openai/gpt-oss-20b', 'TEST_CASES', ?)
				""", edited, org, agent, owner);
		execute("UPDATE brain.agent_definitions SET current_version_id = ? WHERE id = ?", edited, agent);

		standardAgents.upgradePlaceholders();

		assertThat(countRows("SELECT count(*) FROM brain.agent_definitions WHERE id = ? AND current_version_id = ?",
				agent, edited)).isEqualTo(1);
		assertThat(countRows("SELECT count(*) FROM brain.agent_definition_versions WHERE agent_id = ?", agent))
			.isEqualTo(2);
	}

	/** The rows V8 inserts for an existing organization. */
	private static UUID placeholder(UUID org, UUID owner, String key, String roleName) throws Exception {
		UUID role = seedJobRole(org, roleName, true);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("""
				INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, is_standard,
				    created_by)
				VALUES (?, ?, ?, ?, ?, true, ?)
				""", agent, org, key, roleName + " agent", role, owner);
		execute("""
				INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt,
				    allowed_tools, provider, model, output_kind, created_by)
				VALUES (?, ?, ?, 1, ?, ARRAY['list_tasks'], 'groq', 'openai/gpt-oss-120b', 'DESIGN_NOTES', ?)
				""", version, org, agent, "Standard " + roleName + " agent. Prompt version std-1.", owner);
		execute("UPDATE brain.agent_definitions SET current_version_id = ? WHERE id = ?", version, agent);
		return agent;
	}

}
