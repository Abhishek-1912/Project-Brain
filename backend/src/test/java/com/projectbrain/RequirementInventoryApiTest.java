package com.projectbrain;

import static org.hamcrest.Matchers.nullValue;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

import com.jayway.jsonpath.JsonPath;
import com.projectbrain.requirement.AiServiceClient;
import com.projectbrain.requirement.AiServiceException;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(RequirementInventoryApiTest.FakeAiConfig.class)
@TestPropertySource(properties = { "SUPABASE_URL=http://127.0.0.1:1", "APP_CORS_ALLOWED_ORIGINS=http://localhost:5173" })
class RequirementInventoryApiTest extends TeamApiTestBase {

	private static final String CHUNKS = """
			[{"index":0,"lines":[{"number":1,"text":"## Backend","section":"Backend","claimable":false,"kind":"HEADING"},
			  {"number":2,"text":"- POST /auth/login","section":"Backend","claimable":true,"kind":"TEXT"},
			  {"number":3,"text":"- Contact form","section":"Backend","claimable":true,"kind":"TEXT"}]},
			 {"index":1,"lines":[{"number":4,"text":"- Deploy to Render","section":"Deployment","claimable":true,"kind":"TEXT"}]}]
			""";

	@Autowired
	private MockMvc mvc;

	@Autowired
	private FakeAi ai;

	@BeforeEach
	void reset() {
		ai.calls.clear();
		ai.answers = new ArrayList<>(List.of(found("Admin login", 2), found("Deployment", 4)));
		ai.failOnCall = 0;
		ai.fileText = null;
		ai.chunkedText = null;
	}

	@Test
	void extractionListsNumberedRequirementsAndUnclaimedLines() throws Exception {
		Fixture f = fixture();

		extract(f);

		mvc.perform(get(url(f)).with(as(f.viewer)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.items.length()").value(2))
			.andExpect(jsonPath("$.items[0].code").value("REQ-001"))
			.andExpect(jsonPath("$.items[0].section").value("Backend"))
			.andExpect(jsonPath("$.items[0].sourceText").value("- POST /auth/login"))
			.andExpect(jsonPath("$.items[0].status").value("EXTRACTED"))
			.andExpect(jsonPath("$.checkedLines").value(3))
			.andExpect(jsonPath("$.unclaimed.length()").value(1))
			.andExpect(jsonPath("$.unclaimed[0].text").value("- Contact form"))
			.andExpect(jsonPath("$.lineCounts.total").value(4))
			.andExpect(jsonPath("$.lineCounts.inRequirements").value(2))
			.andExpect(jsonPath("$.lineCounts.headings").value(1))
			.andExpect(jsonPath("$.lineCounts.toReview").value(1))
			.andExpect(jsonPath("$.lineCounts.everyLine").value(true))
			.andExpect(jsonPath("$.latestRun.status").value("SUCCEEDED"))
			.andExpect(jsonPath("$.latestRun.inputTokens").value(20));
		assertThat(countRows("SELECT count(*) FROM brain.requirement_part_results WHERE organization_id = ?", f.org))
			.isZero();
	}

	@Test
	void aRetryAfterAFailureReusesFinishedParts() throws Exception {
		Fixture f = fixture();
		ai.failOnCall = 2;
		extract(f);
		mvc.perform(get(url(f)).with(as(f.owner)))
			.andExpect(jsonPath("$.latestRun.status").value("FAILED"))
			.andExpect(jsonPath("$.latestRun.errorCode").value("RATE_LIMITED"))
			.andExpect(jsonPath("$.items.length()").value(0));
		ai.calls.clear();
		ai.failOnCall = 0;
		ai.answers = new ArrayList<>(List.of(found("Deployment", 4)));

		extract(f);

		assertThat(ai.calls).hasSize(1);
		mvc.perform(get(url(f)).with(as(f.owner))).andExpect(jsonPath("$.items.length()").value(2));
	}

	@Test
	void dismissedRequirementsSurviveANewExtractionAndNumbersStay() throws Exception {
		Fixture f = fixture();
		extract(f);
		String body = mvc.perform(get(url(f)).with(as(f.owner))).andReturn().getResponse().getContentAsString();
		String id = JsonPath.read(body, "$.items[0].id");
		String update = """
				{"title":"Admin login","description":"Sign in","category":"AUTH","priority":"HIGH","status":"DISMISSED","version":0}
				""";
		String item = "/api/v1/organizations/" + f.org + "/requirement-items/" + id;
		mvc.perform(patch(item).with(as(f.viewer)).contentType(MediaType.APPLICATION_JSON).content(update))
			.andExpect(status().isForbidden());
		mvc.perform(patch(item).with(as(f.owner)).contentType(MediaType.APPLICATION_JSON).content(update))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DISMISSED"));
		mvc.perform(patch(item).with(as(f.owner)).contentType(MediaType.APPLICATION_JSON).content(update))
			.andExpect(status().isConflict());
		ai.answers = new ArrayList<>(List.of(found("Admin Login", 2), found("Deployment", 4)));
		ai.calls.clear();

		extractFresh(f);

		mvc.perform(get(url(f)).with(as(f.owner)))
			.andExpect(jsonPath("$.items.length()").value(2))
			.andExpect(jsonPath("$.items[0].status").value("DISMISSED"))
			.andExpect(jsonPath("$.items[1].code").value("REQ-002"));
	}

	@Test
	void extractingAgainKeepsNumbersRemembersWordingAndNeverDeletes() throws Exception {
		Fixture f = fixture();
		extract(f);
		String before = mvc.perform(get(url(f)).with(as(f.owner))).andReturn().getResponse().getContentAsString();
		String login = JsonPath.read(before, "$.items[0].id");
		String deployment = JsonPath.read(before, "$.items[1].id");
		// The first is reworded on the same line; the second is not reported again; a third is new.
		ai.answers = new ArrayList<>(List.of(found("Authenticate administrators", 2), found("Contact form", 3)));
		ai.calls.clear();

		extractFresh(f);

		mvc.perform(get(url(f)).with(as(f.owner)))
			.andExpect(jsonPath("$.items.length()").value(3))
			.andExpect(jsonPath("$.items[0].id").value(login))
			.andExpect(jsonPath("$.items[0].code").value("REQ-001"))
			.andExpect(jsonPath("$.items[0].title").value("Authenticate administrators"))
			.andExpect(jsonPath("$.items[0].history[0].before.title").value("Admin login"))
			.andExpect(jsonPath("$.items[0].history[0].before.sourceText").value("- POST /auth/login"))
			.andExpect(jsonPath("$.items[0].notFound").value(false))
			.andExpect(jsonPath("$.items[1].id").value(deployment))
			.andExpect(jsonPath("$.items[1].notFound").value(true))
			.andExpect(jsonPath("$.items[1].sourceText").value("- Deploy to Render"))
			.andExpect(jsonPath("$.items[1].lineRefs[0]").value(4))
			.andExpect(jsonPath("$.items[2].code").value("REQ-003"))
			.andExpect(jsonPath("$.unclaimed.length()").value(0));
	}

	@Test
	void aWrongSourceIsProposedForRepairAndChangesOnlyWhenConfirmed() throws Exception {
		Fixture f = fixture();
		// "Contact form" cites the login line; one more quotes the right words but gives the wrong number.
		ai.answers = new ArrayList<>(List.of("{\"requirements\":[" + item("Contact form", "2") + "]}",
				"{\"requirements\":[" + quoted("Deploy to Render", "2", "- Deploy to Render") + "]}"));
		extract(f);
		String body = mvc.perform(get(url(f)).with(as(f.owner)))
			.andExpect(jsonPath("$.items[0].sourceState").value("NEEDS_REVIEW"))
			.andExpect(jsonPath("$.items[1].sourceState").value("VERIFIED"))
			.andExpect(jsonPath("$.items[1].lineRefs[0]").value(4))
			.andExpect(jsonPath("$.coverage.statements").value(3))
			.andExpect(jsonPath("$.coverage.verified").value(1))
			.andExpect(jsonPath("$.repairs.length()").value(1))
			.andExpect(jsonPath("$.repairs[0].kind").value("USE_LINE"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		String id = JsonPath.read(body, "$.items[0].id");
		String repair = "/api/v1/organizations/" + f.org + "/requirement-items/" + id + "/repair";
		String use = "{\"kind\":\"USE_LINE\",\"version\":0}";
		mvc.perform(post(repair).with(as(f.viewer)).contentType(MediaType.APPLICATION_JSON).content(use))
			.andExpect(status().isForbidden());
		mvc.perform(post(repair).with(as(f.owner)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"kind\":\"SUPERSEDE\",\"version\":0}"))
			.andExpect(status().isUnprocessableContent());

		mvc.perform(post(repair).with(as(f.owner)).contentType(MediaType.APPLICATION_JSON).content(use))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.code").value("REQ-001"))
			.andExpect(jsonPath("$.sourceText").value("- Contact form"))
			.andExpect(jsonPath("$.sourceState").value("VERIFIED"))
			.andExpect(jsonPath("$.history[0].before.sourceText").value("- POST /auth/login"))
			.andExpect(jsonPath("$.history[0].repair").value("USE_LINE"));
		mvc.perform(post(repair).with(as(f.owner)).contentType(MediaType.APPLICATION_JSON).content(use))
			.andExpect(status().isConflict());
		mvc.perform(get(url(f)).with(as(f.owner)))
			.andExpect(jsonPath("$.coverage.verified").value(2))
			.andExpect(jsonPath("$.repairs.length()").value(0));
	}

	@Test
	void aRequirementSaidTwiceIsSetAsideOnlyWhenConfirmedAndCanBeRestored() throws Exception {
		Fixture f = fixture();
		extract(f);
		ai.answers = new ArrayList<>(List.of(found("Admin login session tokens", 2, 3), found("Deployment", 4)));
		ai.calls.clear();
		extractFresh(f);
		String body = mvc.perform(get(url(f)).with(as(f.owner)))
			.andExpect(jsonPath("$.items.length()").value(3))
			.andExpect(jsonPath("$.items[0].sourceState").value("NOT_IN_LATEST"))
			.andExpect(jsonPath("$.repairs[0].kind").value("SUPERSEDE"))
			.andExpect(jsonPath("$.repairs[0].code").value("REQ-003"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		String id = JsonPath.read(body, "$.repairs[0].itemId");
		String item = "/api/v1/organizations/" + f.org + "/requirement-items/" + id;

		mvc.perform(post(item + "/repair").with(as(f.owner)).contentType(MediaType.APPLICATION_JSON)
				.content("{\"kind\":\"SUPERSEDE\",\"version\":0}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("DISMISSED"))
			.andExpect(jsonPath("$.sourceState").value("SUPERSEDED"))
			.andExpect(jsonPath("$.supersededBy[0]").value("REQ-001"));
		mvc.perform(get(url(f)).with(as(f.owner)))
			.andExpect(jsonPath("$.items.length()").value(3))
			.andExpect(jsonPath("$.items[0].sourceState").value("VERIFIED"));

		mvc.perform(patch(item).with(as(f.owner)).contentType(MediaType.APPLICATION_JSON).content("""
				{"title":"Sign in screen","description":"Sign in","category":"AUTH","priority":"HIGH","status":"EXTRACTED","version":1}
				"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.supersededBy.length()").value(0));
	}

	@Test
	void theStoredFileIsReadAgainOnlyWhenItsWordsAreTheSame() throws Exception {
		Fixture f = fixture();
		execute("INSERT INTO brain.requirement_document_files (document_id, organization_id, content) VALUES (?, ?, ?)",
				f.document, f.org, new byte[] { 1 });
		ai.fileText = "Something else entirely";

		extract(f);

		assertThat(ai.chunkedText).isEqualTo("Dummy text");
		assertThat(storedTexts(f, "Dummy text")).isOne();
		ai.answers = new ArrayList<>(List.of(found("Admin login", 2), found("Deployment", 4)));
		ai.calls.clear();
		ai.fileText = "  Dummy text";

		extractFresh(f);

		assertThat(ai.chunkedText).isEqualTo("  Dummy text");
		assertThat(storedTexts(f, "  Dummy text")).isOne();
	}

	private static long storedTexts(Fixture f, String text) throws Exception {
		return countRows("SELECT count(*) FROM brain.requirement_documents WHERE id = ? AND extracted_text = ?",
				f.document, text);
	}

	@Test
	void aRequirementWithoutASourceLineNeedsClarificationAndDuplicatesMerge() throws Exception {
		Fixture f = fixture();
		ai.answers = new ArrayList<>(List.of(found("Admin login", 2), ""));
		ai.answers.set(1, "{\"requirements\":[" + item("admin  LOGIN!", "3,99") + "," + item("Mystery", "99") + "]}");

		extract(f);

		mvc.perform(get(url(f)).with(as(f.owner)))
			.andExpect(jsonPath("$.items.length()").value(2))
			.andExpect(jsonPath("$.items[0].lineRefs.length()").value(2))
			.andExpect(jsonPath("$.items[1].status").value("NEEDS_CLARIFICATION"));
	}

	@Test
	void onlyOwnersAndAdminsExtractAndOtherOrganizationsSeeNothing() throws Exception {
		Fixture f = fixture();
		UUID outsider = seedProfile();
		UUID other = seedOrg(outsider);

		mvc.perform(post(url(f) + "/extract").with(as(f.viewer))).andExpect(status().isForbidden());
		mvc.perform(get(url(f)).with(as(outsider))).andExpect(status().isNotFound());
		mvc.perform(get("/api/v1/organizations/" + other + "/requirements/" + f.document + "/inventory").with(as(outsider)))
			.andExpect(status().isNotFound());
	}

	@Test
	void storiesAreWrittenFromTheInventoryUntilEveryRequirementIsCovered() throws Exception {
		Fixture f = fixture();
		seedJobRole(f.org, "Developer", true);
		extract(f);
		String document = "/api/v1/organizations/" + f.org + "/requirements/" + f.document;
		run(f, document + "/analyze");
		mvc.perform(get(document + "/coverage").with(as(f.viewer)))
			.andExpect(jsonPath("$.uncovered").value(2));
		ai.storyCalls.clear();

		run(f, document + "/stories/generate");

		assertThat(ai.storyCalls).hasSize(2);
		assertThat(ai.storyCalls.get(1).requirements()).extracting(item -> item.code()).containsExactly("REQ-002");
		mvc.perform(get(document + "/stories").with(as(f.viewer)))
			.andExpect(jsonPath("$.items.length()").value(2))
			.andExpect(jsonPath("$.items[0].epic").value("Access"))
			.andExpect(jsonPath("$.items[0].requirementCodes[0]").value("REQ-001"))
			.andExpect(jsonPath("$.items[0].requirementCodes.length()").value(1));
		mvc.perform(get(document + "/coverage").with(as(f.viewer)))
			.andExpect(jsonPath("$.total").value(2))
			.andExpect(jsonPath("$.full").value(2))
			.andExpect(jsonPath("$.issues.length()").value(0));
		assertThat(countRows("SELECT count(*) FROM brain.requirement_part_results WHERE organization_id = ?", f.org))
			.isZero();
	}

	@Test
	void handWrittenWorkSurvivesRegenerationAndDependenciesNeverCircle() throws Exception {
		Fixture f = fixture();
		seedJobRole(f.org, "Developer", true);
		extract(f);
		String document = "/api/v1/organizations/" + f.org + "/requirements/" + f.document;
		String org = "/api/v1/organizations/" + f.org;
		run(f, document + "/analyze");
		run(f, document + "/stories/generate");
		String body = mvc.perform(get(document + "/stories").with(as(f.owner))).andReturn().getResponse().getContentAsString();
		String first = JsonPath.read(body, "$.items[0].id");
		String second = JsonPath.read(body, "$.items[1].id");
		assertThat((String) JsonPath.read(body, "$.items[1].dependsOn[0]")).isEqualTo(first);
		mvc.perform(put(org + "/stories/" + first + "/dependencies").with(as(f.owner))
				.contentType(MediaType.APPLICATION_JSON).content("{\"storyIds\":[\"" + second + "\"]}"))
			.andExpect(status().isUnprocessableContent());
		String manual = """
				{"title":"Backups run nightly","asA":"owner","iWant":"backups","soThat":"data is safe",
				 "acceptanceCriteria":["A copy exists"],"priority":"LOW"}
				""";
		mvc.perform(post(document + "/stories").with(as(f.viewer)).contentType(MediaType.APPLICATION_JSON).content(manual))
			.andExpect(status().isForbidden());
		mvc.perform(post(document + "/stories").with(as(f.owner)).contentType(MediaType.APPLICATION_JSON).content(manual))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.origin").value("MANUAL"))
			.andExpect(jsonPath("$.epic").value(nullValue()))
			.andExpect(jsonPath("$.feature").value(nullValue()));
		ai.storyCalls.clear();

		String picked = "{\"storyIds\":[\"" + second + "\"]}";
		String accepted = mvc.perform(post(document + "/stories/regenerate").with(as(f.owner))
				.contentType(MediaType.APPLICATION_JSON).content(picked))
			.andExpect(status().isAccepted()).andReturn().getResponse().getContentAsString();
		await(UUID.fromString(JsonPath.read(accepted, "$.runId")));

		assertThat(ai.storyCalls).hasSize(1);
		assertThat(ai.storyCalls.get(0).requirements()).extracting(item -> item.code()).containsExactly("REQ-002");
		mvc.perform(get(document + "/stories").with(as(f.owner)))
			.andExpect(jsonPath("$.items.length()").value(3))
			.andExpect(jsonPath("$.items[0].id").value(first));
		mvc.perform(get(document + "/story-history").with(as(f.viewer)))
			.andExpect(jsonPath("$[0].changes.kept").value(2))
			.andExpect(jsonPath("$[0].changes.removed[0].title").value("Story REQ-002"));
	}

	@Test
	void stagesAreRefusedUntilTheirInputsAreReady() throws Exception {
		Fixture f = fixture();
		String document = "/api/v1/organizations/" + f.org + "/requirements/" + f.document;
		refused(f, document + "/analyze", "Extract requirements first.");
		refused(f, document + "/stories/generate", "Extract requirements first.");
		extract(f);
		refused(f, document + "/stories/generate", "Analyze the document first.");
		run(f, document + "/analyze");
		execute("""
				INSERT INTO brain.clarification_questions
				    (id, organization_id, analysis_id, document_id, question_key, position, question, reason, essential)
				SELECT gen_random_uuid(), organization_id, id, document_id, 'DECISION:DATABASE', 90, 'Which database?',
				       'Not stated.', true
				FROM brain.requirement_analyses WHERE document_id = ?
				""", f.document);
		refused(f, document + "/stories/generate", "1 essential question needs an answer or Not needed.");
		execute("""
				UPDATE brain.clarification_questions SET status = 'DISMISSED', answered_by = ?, answered_at = now()
				WHERE document_id = ?
				""", f.owner, f.document);
		execute("UPDATE brain.requirement_documents SET version_number = 2 WHERE id = ?", f.document);
		refused(f, document + "/analyze", "The document changed. Extract requirements again first.");
		mvc.perform(get(document + "/pipeline").with(as(f.viewer)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.stages[0].state").value("READY"))
			.andExpect(jsonPath("$.stages[3].state").value("BLOCKED"));
	}

	@Test
	void settlingTheQuestionMakesAnUnclearRequirementReady() throws Exception {
		Fixture f = fixture();
		String org = "/api/v1/organizations/" + f.org;
		String document = org + "/requirements/" + f.document;
		extract(f);
		execute("""
				UPDATE brain.requirement_items SET status = 'NEEDS_CLARIFICATION', question = 'Which login method?'
				WHERE document_id = ? AND code_number = 1
				""", f.document);
		run(f, document + "/analyze");
		mvc.perform(get(document + "/pipeline").with(as(f.owner)))
			.andExpect(jsonPath("$.unresolvedRequirements[0]").value("REQ-001"));
		UUID question = id("SELECT id FROM brain.clarification_questions WHERE document_id = ? AND question_key = 'UNCLEAR:REQ-001'",
				f.document);
		mvc.perform(patch(org + "/clarifications/" + question).with(as(f.owner))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"status\":\"ANSWERED\",\"answer\":\"Email\",\"version\":0}"))
			.andExpect(status().isOk());

		mvc.perform(get(document + "/pipeline").with(as(f.owner)))
			.andExpect(jsonPath("$.unresolvedRequirements").isEmpty());
		mvc.perform(get(url(f)).with(as(f.owner))).andExpect(jsonPath("$.items[0].status").value("EXTRACTED"));
	}

	@Test
	void generatingStoriesAgainWithNothingChangedCallsNoModel() throws Exception {
		Fixture f = fixture();
		String document = "/api/v1/organizations/" + f.org + "/requirements/" + f.document;
		extract(f);
		run(f, document + "/analyze");
		run(f, document + "/stories/generate");
		ai.storyCalls.clear();

		mvc.perform(post(document + "/stories/generate").with(as(f.owner)))
			.andExpect(status().isAccepted())
			.andExpect(jsonPath("$.reused").value(true));
		assertThat(ai.storyCalls).isEmpty();
		mvc.perform(post(document + "/stories/generate?fresh=true").with(as(f.owner)))
			.andExpect(jsonPath("$.reused").value(false));
	}

	private static UUID id(String sql, UUID parameter) throws Exception {
		try (var admin = adminConnection(); var statement = admin.prepareStatement(sql)) {
			statement.setObject(1, parameter);
			try (var rows = statement.executeQuery()) {
				assertThat(rows.next()).isTrue();
				return rows.getObject(1, UUID.class);
			}
		}
	}

	private void refused(Fixture f, String url, String detail) throws Exception {
		mvc.perform(post(url).with(as(f.owner)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.detail").value(detail));
	}

	private static String item(String title, String refs) {
		return "{\"title\":\"" + title + "\",\"description\":\"Sign in\",\"category\":\"AUTH\",\"module\":\"Auth\","
				+ "\"priority\":\"HIGH\",\"lineRefs\":[" + refs + "],\"ambiguous\":false,\"question\":null}";
	}

	private static String quoted(String title, String refs, String quote) {
		return item(title, refs).replace("\"ambiguous\"", "\"quote\":\"" + quote + "\",\"ambiguous\"");
	}

	private static String found(String title, int... refs) {
		StringBuilder list = new StringBuilder();
		for (int ref : refs) {
			list.append(list.isEmpty() ? "" : ",").append(ref);
		}
		return "{\"requirements\":[" + item(title, list.toString()) + "]}";
	}

	private static String url(Fixture f) {
		return "/api/v1/organizations/" + f.org + "/requirements/" + f.document + "/inventory";
	}

	@Test
	void extractingAnUnchangedDocumentAgainCallsNoModel() throws Exception {
		Fixture f = fixture();
		extract(f);
		ai.calls.clear();

		for (int click = 0; click < 4; click++) {
			mvc.perform(post(url(f) + "/extract").with(as(f.owner)))
				.andExpect(status().isAccepted())
				.andExpect(jsonPath("$.reused").value(true));
		}

		assertThat(ai.calls).isEmpty();
		assertThat(countRows("SELECT count(*) FROM brain.ai_runs WHERE organization_id = ?", f.org)).isEqualTo(1);
	}

	private void extractFresh(Fixture f) throws Exception {
		run(f, url(f) + "/extract?fresh=true");
	}

	private void extract(Fixture f) throws Exception {
		run(f, url(f) + "/extract");
	}

	private void run(Fixture f, String target) throws Exception {
		String body = mvc.perform(post(target).with(as(f.owner)))
			.andExpect(status().isAccepted())
			.andReturn()
			.getResponse()
			.getContentAsString();
		await(UUID.fromString(JsonPath.read(body, "$.runId")));
	}

	private void await(UUID run) throws Exception {
		for (int attempt = 0; attempt < 200; attempt++) {
			if (countRows("SELECT count(*) FROM brain.ai_runs WHERE id = ? AND status IN ('SUCCEEDED', 'FAILED')", run) == 1) {
				return;
			}
			Thread.sleep(25);
		}
		throw new AssertionError("The run did not finish");
	}

	private Fixture fixture() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		UUID viewer = seedMember(org, "VIEWER");
		UUID project = seedProject(org, owner, "ACTIVE");
		UUID document = UUID.randomUUID();
		execute("""
				INSERT INTO brain.requirement_documents
				    (id, organization_id, project_id, name, media_type, size_bytes, sha256, extracted_text,
				     dummy_data_confirmed, uploaded_by)
				VALUES (?, ?, ?, 'dummy.md', 'text/markdown', 23, ?, 'Dummy text', true, ?)
				""", document, org, project, "a".repeat(64), owner);
		return new Fixture(owner, org, viewer, document);
	}

	private record Fixture(UUID owner, UUID org, UUID viewer, UUID document) {
	}

	static class FakeAi implements AiServiceClient {

		final List<JsonNode> calls = new CopyOnWriteArrayList<>();

		volatile List<String> answers;

		volatile int failOnCall;

		private final JsonMapper json = JsonMapper.builder().build();

		volatile String fileText;

		volatile String chunkedText;

		@Override
		public ExtractedText extract(String filename, String contentType, byte[] content) {
			if (fileText == null) {
				throw new AiServiceException("UNAVAILABLE");
			}
			return new ExtractedText(fileText, fileText.length());
		}

		final List<ModuleStoriesRequest> storyCalls = new CopyOnWriteArrayList<>();

		@Override
		public GeneratedResult analyze(String text, List<ClarificationAnswer> given) {
			return new GeneratedResult(json.readTree("""
					{"summary":"Dummy","features":[],"users":[],"gaps":[],"risks":[],"questions":[]}
					"""), new AiUsage("groq", "openai/gpt-oss-120b", "analysis-v3", 1, 1));
		}

		/** Writes a story for the first requirement it is given only, so the rest have to be asked for again. */
		@Override
		public GeneratedResult generateModuleStories(ModuleStoriesRequest request) {
			storyCalls.add(request);
			String code = request.requirements().get(0).code();
			return new GeneratedResult(json.readTree("""
					{"epic":"Access","stories":[{"title":"Story %s","asA":"admin","iWant":"it","soThat":"it works",
					 "acceptanceCriteria":["It works"],"priority":"HIGH","jobRole":"Developer","feature":"Login",
					 "requirementIds":["%s","REQ-999"],"dependsOn":["Story REQ-001","Story %s"]}]}
					""".formatted(code, code, code)), new AiUsage("groq", "openai/gpt-oss-120b", "stories-v2", 7, 3));
		}

		@Override
		public RequirementChunks requirementChunks(String text) {
			chunkedText = text;
			return new RequirementChunks(json.readTree(CHUNKS), "requirements-v1");
		}

		@Override
		public GeneratedResult extractRequirements(JsonNode lines) {
			calls.add(lines);
			if (calls.size() == failOnCall) {
				throw new AiServiceException("RATE_LIMITED");
			}
			return new GeneratedResult(json.readTree(answers.get(calls.size() - 1)),
					new AiUsage("groq", "openai/gpt-oss-120b", "requirements-v1", 10, 5));
		}

	}

	@TestConfiguration
	static class FakeAiConfig {

		@Bean
		@Primary
		FakeAi fakeAi() {
			return new FakeAi();
		}

	}

}
