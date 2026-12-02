package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import com.projectbrain.requirement.AiServiceClient;
import com.projectbrain.support.TeamApiTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(UsageApiTest.FakeAiConfig.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173",
		"projectbrain.ai.models[0].provider=groq", "projectbrain.ai.models[0].model=priced-model",
		"projectbrain.ai.models[0].display-name=Priced model", "projectbrain.ai.models[0].billing-tier=PAID",
		"projectbrain.ai.models[0].input-usd-per-million=1", "projectbrain.ai.models[0].output-usd-per-million=2",
		"projectbrain.ai.models[0].tier=STRONG" })
class UsageApiTest extends TeamApiTestBase {

	private static final String BLOCKED = "The monthly AI budget is used up. The Owner can raise it on the Usage page.";

	private static final String THIS_MONTH = "now()";

	private static final String LAST_MONTH = "date_trunc('month', now(), 'UTC') - interval '1 day'";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private FakeAi ai;

	@BeforeEach
	void resetAi() {
		ai.analysis = """
				{"summary":"Updated","features":[],"users":[],"gaps":[],"risks":[],"questions":[]}
				""";
	}

	@Test
	void monthTotalsIgnoreLastMonthAndCountKnowledgeAnswers() throws Exception {
		Fixture f = fixture();
		run(f, "CONTRACT_DRAFT", 100, 50, "0.5", THIS_MONTH);
		run(f, "CONTRACT_DRAFT", 1000, 1000, "10", LAST_MONTH);
		answer(f, 1_000_000, 500_000, THIS_MONTH);
		answer(f, 1_000_000, 0, LAST_MONTH);

		usage(f, f.owner)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.month.costUsd").value(2.5))
			.andExpect(jsonPath("$.month.tokens").value(1_500_150))
			.andExpect(jsonPath("$.budget.monthlyLimitUsd").value(5.0))
			.andExpect(jsonPath("$.budget.monthlyTokenLimit").value(2_000_000))
			.andExpect(jsonPath("$.budget.warnPercent").value(80))
			.andExpect(jsonPath("$.byProject.length()").value(1))
			.andExpect(jsonPath("$.byProject[0].projectId").value(f.project.toString()))
			.andExpect(jsonPath("$.byProject[0].monthCostUsd").value(2.5))
			.andExpect(jsonPath("$.byProject[0].monthTokens").value(1_500_150))
			.andExpect(jsonPath("$.byProject[0].totalCostUsd").value(13.5))
			.andExpect(jsonPath("$.byProject[0].totalTokens").value(2_502_150))
			.andExpect(jsonPath("$.recentRuns.length()").value(2))
			.andExpect(jsonPath("$.recentRuns[0].costUsd").value(0.5))
			.andExpect(jsonPath("$.recentRuns[0].runType").value("CONTRACT_DRAFT"));
	}

	@Test
	void spendIsGroupedByAgent() throws Exception {
		Fixture f = fixture();
		UUID role = seedJobRole(f.org, "Backend", true);
		UUID agent = UUID.randomUUID();
		UUID version = UUID.randomUUID();
		execute("""
				INSERT INTO brain.agent_definitions (id, organization_id, key, name, approver_job_role_id, created_by)
				VALUES (?, ?, 'BACKEND', 'Backend agent', ?, ?)
				""", agent, f.org, role, f.owner);
		execute("""
				INSERT INTO brain.agent_definition_versions (id, organization_id, agent_id, version, role_prompt,
				    allowed_tools, provider, model, output_kind, created_by)
				VALUES (?, ?, ?, 1, 'Prompt', ARRAY['list_tasks'], 'groq', 'priced-model', 'DRAFT_CODE', ?)
				""", version, f.org, agent, f.owner);
		UUID task = UUID.randomUUID();
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, task_id, agent_version_id,
				    contract_version, previous_task_status, requested_by, provider, model, input_tokens, output_tokens, cost_usd,
				    worker_seconds)
				VALUES (?, ?, ?, 'AGENT', 'SUCCEEDED', ?, ?, 1, 'TODO', ?, 'groq', 'priced-model', 30, 20, 1.25, 340)
				""", UUID.randomUUID(), f.org, f.project, task, version, f.owner);

		usage(f, f.owner)
			.andExpect(jsonPath("$.byAgent.length()").value(1))
			.andExpect(jsonPath("$.byAgent[0].agentId").value(agent.toString()))
			.andExpect(jsonPath("$.byAgent[0].name").value("Backend agent"))
			.andExpect(jsonPath("$.byAgent[0].monthCostUsd").value(1.25))
			.andExpect(jsonPath("$.byAgent[0].totalTokens").value(50))
			.andExpect(jsonPath("$.recentRuns[0].agentName").value("Backend agent"))
			.andExpect(jsonPath("$.recentRuns[0].taskId").value(task.toString()))
			.andExpect(jsonPath("$.recentRuns[0].model").value("priced-model"))
			.andExpect(jsonPath("$.recentRuns[0].workerSeconds").value(340));
	}

	@Test
	void warnsAtTheWarningPercentWithoutBlocking() throws Exception {
		Fixture f = fixture();
		setBudget(f, f.owner, "10", 1000, 80).andExpect(status().isOk());
		run(f, "CONTRACT_DRAFT", 799, 0, "0", THIS_MONTH);
		usage(f, f.owner).andExpect(jsonPath("$.warning").value(false)).andExpect(jsonPath("$.blocked").value(false));

		run(f, "CONTRACT_DRAFT", 1, 0, "0", THIS_MONTH);
		usage(f, f.owner).andExpect(jsonPath("$.warning").value(true)).andExpect(jsonPath("$.blocked").value(false));
	}

	private static void plan(Fixture f, String planKey) throws Exception {
		execute("INSERT INTO brain.organization_subscriptions (organization_id, plan_key, status) VALUES (?, ?, 'ACTIVE') "
				+ "ON CONFLICT (organization_id) DO UPDATE SET plan_key = ?", f.org, planKey, planKey);
	}

	@Test
	void thePlanCeilingHoldsTheBudgetDownWithoutRewritingTheSavedSetting() throws Exception {
		Fixture f = fixture();
		execute("INSERT INTO brain.organization_budgets (organization_id, monthly_limit_usd, monthly_token_limit, warn_percent) "
				+ "VALUES (?, 10, 5000000, 80)", f.org);
		plan(f, "STARTER");
		usage(f, f.owner).andExpect(jsonPath("$.budget.monthlyLimitUsd").value(5.0))
			.andExpect(jsonPath("$.budget.monthlyTokenLimit").value(2_000_000));
		run(f, "CONTRACT_DRAFT", 10, 10, "5.00", THIS_MONTH);
		usage(f, f.owner).andExpect(jsonPath("$.blocked").value(true));
		plan(f, "TEAM");
		usage(f, f.owner).andExpect(jsonPath("$.budget.monthlyLimitUsd").value(10.0))
			.andExpect(jsonPath("$.budget.monthlyTokenLimit").value(5_000_000))
			.andExpect(jsonPath("$.blocked").value(false));
		assertThat(countRows("SELECT count(*) FROM brain.organization_budgets WHERE organization_id = ? "
				+ "AND monthly_limit_usd = 10 AND monthly_token_limit = 5000000", f.org)).isEqualTo(1);
	}

	@Test
	void savingABudgetAboveThePlanCeilingIsRefused() throws Exception {
		Fixture f = fixture();
		plan(f, "STARTER");
		setBudget(f, f.owner, "50", 1000, 80).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Your plan allows an AI budget of up to $5.00."));
		setBudget(f, f.owner, "3", 1000, 80).andExpect(status().isOk());
		setBudget(f, f.owner, "3", 3_000_000, 80).andExpect(status().isUnprocessableContent())
			.andExpect(jsonPath("$.detail").value("Your plan allows an AI budget of up to 2,000,000 tokens."));
	}

	@Test
	void blocksAtTheTokenLimit() throws Exception {
		Fixture f = fixture();
		setBudget(f, f.owner, "10", 1000, 80);
		run(f, "CONTRACT_DRAFT", 600, 400, "0", THIS_MONTH);

		usage(f, f.owner).andExpect(jsonPath("$.blocked").value(true));
	}

	@Test
	void blocksAtTheCostLimit() throws Exception {
		Fixture f = fixture();
		setBudget(f, f.owner, "2", 1_000_000, 80);
		run(f, "CONTRACT_DRAFT", 1, 1, "2", THIS_MONTH);

		usage(f, f.owner).andExpect(jsonPath("$.blocked").value(true));
	}

	@Test
	void usedUpBudgetRefusesAnalysisStoriesArchitectureAndAsk() throws Exception {
		Fixture f = fixture();
		setBudget(f, f.owner, "0", 2_000_000, 80);
		UUID document = document(f);

		String base = ORGS + "/" + f.org;
		for (String url : List.of(base + "/requirements/" + document + "/analyze",
				base + "/requirements/" + document + "/stories/generate",
				base + "/projects/" + f.project + "/architecture/generate")) {
			mvc.perform(post(url).with(as(f.owner)))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.detail").value(BLOCKED));
		}
		mvc.perform(post(base + "/projects/" + f.project + "/knowledge/ask").with(as(f.owner))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"question\":\"What is this?\"}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(BLOCKED));

		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ?", f.org)).isZero();
	}

	@Test
	void finishedRunRecordsItsCost() throws Exception {
		Fixture f = fixture();
		UUID document = document(f);

		mvc.perform(post(ORGS + "/" + f.org + "/requirements/" + document + "/analyze").with(as(f.owner)))
			.andExpect(status().isAccepted());

		awaitRun(f, "SUCCEEDED");
		assertThat(countRows("""
				SELECT count(*) FROM brain.ai_runs
				WHERE organization_id = ? AND cost_usd = 0.002 AND billing_tier = 'PAID'
				""", f.org)).isEqualTo(1);
	}

	@Test
	void runWithInvalidOutputStillRecordsWhatItSpent() throws Exception {
		Fixture f = fixture();
		UUID document = document(f);
		ai.analysis = "{}";

		mvc.perform(post(ORGS + "/" + f.org + "/requirements/" + document + "/analyze").with(as(f.owner)))
			.andExpect(status().isAccepted());

		awaitRun(f, "FAILED");
		assertThat(countRows("""
				SELECT count(*) FROM brain.ai_runs
				WHERE organization_id = ? AND input_tokens = 1000 AND output_tokens = 500 AND cost_usd = 0.002
				""", f.org)).isEqualTo(1);
	}

	@Test
	void adminReadsUsageButOnlyTheOwnerChangesTheBudget() throws Exception {
		Fixture f = fixture();
		UUID admin = seedMember(f.org, "ADMIN");
		UUID member = seedMember(f.org, "MEMBER");

		usage(f, admin).andExpect(status().isOk());
		usage(f, member).andExpect(status().isForbidden());
		setBudget(f, admin, "100", 1000, 80).andExpect(status().isForbidden());
		assertThat(countRows("SELECT count(*) FROM brain.organization_budgets WHERE organization_id = ?", f.org)).isZero();
	}

	@Test
	void budgetChangeIsAuditedWithOldAndNewValues() throws Exception {
		Fixture f = fixture();

		setBudget(f, f.owner, "12.50", 1000, 70)
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.monthlyLimitUsd").value(12.5))
			.andExpect(jsonPath("$.monthlyTokenLimit").value(1000))
			.andExpect(jsonPath("$.warnPercent").value(70));
		setBudget(f, f.owner, "20", 2000, 90).andExpect(status().isOk());

		assertThat(countRows("""
				SELECT count(*) FROM brain.audit_events
				WHERE organization_id = ? AND action = 'BUDGET_UPDATED'
				  AND metadata->'old'->>'monthlyTokenLimit' = '2000000' AND metadata->'new'->>'monthlyTokenLimit' = '1000'
				""", f.org)).isEqualTo(1);
		assertThat(countRows("""
				SELECT count(*) FROM brain.audit_events
				WHERE organization_id = ? AND action = 'BUDGET_UPDATED'
				  AND metadata->'old'->>'warnPercent' = '70' AND metadata->'new'->>'warnPercent' = '90'
				""", f.org)).isEqualTo(1);
	}

	@Test
	void invalidBudgetIsRefused() throws Exception {
		Fixture f = fixture();

		setBudget(f, f.owner, "-1", 1000, 80).andExpect(status().isUnprocessableContent());
		setBudget(f, f.owner, "100001", 1000, 80).andExpect(status().isUnprocessableContent());
		setBudget(f, f.owner, "1", -1, 80).andExpect(status().isUnprocessableContent());
		setBudget(f, f.owner, "1", 10_000_000_001L, 80).andExpect(status().isUnprocessableContent());
		setBudget(f, f.owner, "1", 1000, 0).andExpect(status().isUnprocessableContent());
		setBudget(f, f.owner, "1", 1000, 101).andExpect(status().isUnprocessableContent());
	}

	@Test
	void anotherOrganizationsUsageIsNotFound() throws Exception {
		Fixture f = fixture();
		Fixture other = fixture();

		usage(f, other.owner).andExpect(status().isNotFound());
		setBudget(f, other.owner, "1", 1, 80).andExpect(status().isNotFound());
		mvc.perform(get(ORGS + "/" + f.org + "/ai-models").with(as(other.owner))).andExpect(status().isNotFound());
	}

	@Test
	void anyMemberListsTheModels() throws Exception {
		Fixture f = fixture();
		UUID viewer = seedMember(f.org, "VIEWER");

		mvc.perform(get(ORGS + "/" + f.org + "/ai-models").with(as(viewer)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].provider").value("groq"))
			.andExpect(jsonPath("$[0].model").value("priced-model"))
			.andExpect(jsonPath("$[0].displayName").value("Priced model"))
			.andExpect(jsonPath("$[0].billingTier").value("PAID"))
			.andExpect(jsonPath("$[0].inputUsdPerMillion").value(1))
			.andExpect(jsonPath("$[0].tier").value("STRONG"));
	}

	private record Fixture(UUID owner, UUID org, UUID project) {
	}

	private static Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		return new Fixture(owner, org, seedProject(org, owner, "ACTIVE"));
	}

	private static UUID document(Fixture f) throws Exception {
		UUID document = UUID.randomUUID();
		execute("""
				INSERT INTO brain.requirement_documents
				    (id, organization_id, project_id, name, media_type, size_bytes, sha256, extracted_text,
				     dummy_data_confirmed, uploaded_by)
				VALUES (?, ?, ?, 'dummy.md', 'text/markdown', 23, ?, 'Users can book a table.', true, ?)
				""", document, f.org, f.project, "a".repeat(64), f.owner);
		return document;
	}

	private static void run(Fixture f, String type, int input, int output, String cost, String createdAt)
			throws Exception {
		execute("""
				INSERT INTO brain.ai_runs (id, organization_id, project_id, run_type, status, requested_by,
				    input_tokens, output_tokens, cost_usd, created_at)
				VALUES (?, ?, ?, ?, 'SUCCEEDED', ?, ?, ?, ?, %s)
				""".formatted(createdAt), UUID.randomUUID(), f.org, f.project, type, f.owner, input, output,
				new BigDecimal(cost));
	}

	private static void answer(Fixture f, int input, int output, String createdAt) throws Exception {
		execute("""
				INSERT INTO brain.knowledge_answers (id, organization_id, project_id, asked_by, question, found,
				    provider, model, input_tokens, output_tokens, created_at)
				VALUES (?, ?, ?, ?, 'Question?', false, 'groq', 'priced-model', ?, ?, %s)
				""".formatted(createdAt), UUID.randomUUID(), f.org, f.project, f.owner, input, output);
	}

	private ResultActions usage(Fixture f, UUID user) throws Exception {
		return mvc.perform(get(ORGS + "/" + f.org + "/usage").with(as(user)));
	}

	private ResultActions setBudget(Fixture f, UUID user, String usd, long tokens, int warn) throws Exception {
		return mvc.perform(put(ORGS + "/" + f.org + "/budget").with(as(user))
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"monthlyLimitUsd\":%s,\"monthlyTokenLimit\":%d,\"warnPercent\":%d}".formatted(usd, tokens, warn)));
	}

	private static void awaitRun(Fixture f, String expected) throws Exception {
		long deadline = System.currentTimeMillis() + 5000;
		while (countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ? AND status = ?", f.org,
				expected) == 0) {
			assertThat(System.currentTimeMillis()).as("run reaches " + expected).isLessThan(deadline);
			Thread.sleep(50);
		}
	}

	@TestConfiguration
	static class FakeAiConfig {

		@Bean
		@Primary
		FakeAi usageFakeAi() {
			return new FakeAi();
		}

	}

	static class FakeAi implements AiServiceClient {

		volatile String analysis;

		@Override
		public ExtractedText extract(String filename, String contentType, byte[] content) {
			throw new UnsupportedOperationException();
		}

		@Override
		public GeneratedResult analyze(String text, List<ClarificationAnswer> answers) {
			return new GeneratedResult(JsonMapper.builder().build().readTree(analysis),
					new AiUsage("groq", "priced-model", "analysis-v1", 1000, 500));
		}

		@Override
		public GeneratedResult generateStories(StoriesRequest request) {
			throw new UnsupportedOperationException();
		}

	}

}
