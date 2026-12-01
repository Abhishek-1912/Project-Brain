package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import com.nimbusds.jose.crypto.RSASSAVerifier;
import com.nimbusds.jwt.SignedJWT;
import com.projectbrain.delivery.GitHubClient.ChangedFile;
import com.projectbrain.delivery.GitHubClient.PullRequest;
import com.projectbrain.delivery.GitHubClient.RepoInfo;
import com.projectbrain.delivery.GitHubClient.RepoRef;
import com.projectbrain.delivery.GitHubClient.TagResult;
import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class HttpGitHubClientTest {

	private static final RepoRef REPO = new RepoRef("acme", "shop");

	private final JsonMapper json = JsonMapper.builder().build();

	private FakeGitHub github;

	private KeyPair keys;

	private MutableClock clock;

	private GitHubAppTokens tokens;

	private HttpGitHubClient client;

	private final InstallationToken token = new InstallationToken("ghs_secret", Instant.now().plusSeconds(3600));

	@BeforeEach
	void setUp() throws Exception {
		github = new FakeGitHub();
		KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
		generator.initialize(2048);
		keys = generator.generateKeyPair();
		String pem = "-----BEGIN PRIVATE KEY-----\n"
				+ Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(keys.getPrivate().getEncoded())
				+ "\n-----END PRIVATE KEY-----\n";
		GitHubProperties properties = new GitHubProperties(github.url(), "12345", pem, "project-brain-test",
				Duration.ofSeconds(120));
		clock = new MutableClock(Instant.parse("2026-11-30T10:00:00Z"));
		client = new HttpGitHubClient(properties, json);
		tokens = new GitHubAppTokens(properties, json, clock);
	}

	@AfterEach
	void tearDown() {
		github.close();
	}

	@Test
	void installationTokenIsLimitedToOneRepositoryAndTheAskedPermissions() throws Exception {
		github.on("POST", "/app/installations/7/access_tokens", 201,
				"{\"token\":\"ghs_one\",\"expires_at\":\"2026-11-30T11:00:00Z\"}");

		InstallationToken result = tokens.installationToken(7, 42, Map.of("contents", "write"));

		assertThat(result.token()).isEqualTo("ghs_one");
		assertThat(result.expiresAt()).isEqualTo(Instant.parse("2026-11-30T11:00:00Z"));
		FakeGitHub.Request request = github.requests("POST", "/app/installations/7/access_tokens").get(0);
		JsonNode body = json.readTree(request.body());
		assertThat(body.get("repository_ids").get(0).asLong()).isEqualTo(42);
		assertThat(body.get("repository_ids").size()).isEqualTo(1);
		assertThat(body.get("permissions").get("contents").asString()).isEqualTo("write");
		assertThat(body.get("permissions").size()).isEqualTo(1);

		SignedJWT jwt = SignedJWT.parse(request.authorization().substring("Bearer ".length()));
		assertThat(jwt.verify(new RSASSAVerifier((RSAPublicKey) keys.getPublic()))).isTrue();
		assertThat(jwt.getJWTClaimsSet().getIssuer()).isEqualTo("12345");
		assertThat(jwt.getJWTClaimsSet().getIssueTime().toInstant()).isEqualTo(clock.instant().minusSeconds(60));
		assertThat(jwt.getJWTClaimsSet().getExpirationTime().toInstant()).isEqualTo(clock.instant().plusSeconds(540));
	}

	@Test
	void aCachedTokenIsReusedAndRefreshedNearItsExpiry() {
		github.on("POST", "/app/installations/7/access_tokens", 201,
				"{\"token\":\"ghs_one\",\"expires_at\":\"2026-11-30T11:00:00Z\"}");

		tokens.installationToken(7, 42, Map.of("contents", "write"));
		clock.set(Instant.parse("2026-11-30T10:54:00Z"));
		tokens.installationToken(7, 42, Map.of("contents", "write"));
		assertThat(github.requests()).hasSize(1);

		tokens.installationToken(7, 42, Map.of("contents", "write", "pull_requests", "write"));
		assertThat(github.requests()).hasSize(2);

		clock.set(Instant.parse("2026-11-30T10:56:00Z"));
		tokens.installationToken(7, 42, Map.of("contents", "write"));
		assertThat(github.requests()).hasSize(3);
	}

	@Test
	void aLinkingTokenNamesTheRepositoryAndIsNotCached() throws Exception {
		github.on("POST", "/app/installations/7/access_tokens", 201,
				"{\"token\":\"ghs_link\",\"expires_at\":\"2026-11-30T11:00:00Z\"}");

		tokens.installationTokenForName(7, "shop", Map.of("metadata", "read"));
		tokens.installationTokenForName(7, "shop", Map.of("metadata", "read"));

		List<FakeGitHub.Request> calls = github.requests("POST", "/app/installations/7/access_tokens");
		assertThat(calls).hasSize(2);
		JsonNode body = json.readTree(calls.get(0).body());
		assertThat(body.get("repositories").get(0).asString()).isEqualTo("shop");
		assertThat(body.has("repository_ids")).isFalse();
	}

	@Test
	void theTokenIsNeverPrinted() {
		assertThat(token.toString()).doesNotContain("ghs_secret");
	}

	@Test
	void comparesTwoCommits() {
		github.on("GET", "/repos/acme/shop/compare/aaa1111...bbb2222", 200,
				"{\"files\":[{\"filename\":\"src/test/ATest.java\",\"status\":\"added\",\"additions\":5,"
						+ "\"deletions\":0}]}");
		assertThat(client.compare(token, REPO, "aaa1111", "bbb2222"))
			.containsExactly(new ChangedFile("src/test/ATest.java", "added", 5, 0));
	}

	@Test
	void aRenameIsReportedUnderBothNames() {
		github.on("GET", "/repos/acme/shop/compare/aaa1111...bbb2222", 200,
				"{\"files\":[{\"filename\":\"src/test/App.java\",\"previous_filename\":\"src/main/App.java\","
						+ "\"status\":\"renamed\"}]}");
		assertThat(client.compare(token, REPO, "aaa1111", "bbb2222")).extracting(ChangedFile::path)
			.containsExactly("src/test/App.java", "src/main/App.java");
	}

	@Test
	void aComparisonTooLargeToListCompletelyIsAFailure() {
		String file = "{\"filename\":\"tests/a.py\",\"status\":\"added\"}";
		github.on("GET", "/repos/acme/shop/compare/aaa1111...bbb2222", 200,
				"{\"files\":[" + (file + ",").repeat(299) + file + "]}");
		assertThatThrownBy(() -> client.compare(token, REPO, "aaa1111", "bbb2222"))
			.isInstanceOfSatisfying(GitHubException.class, ex -> assertThat(ex.code()).isEqualTo("TOO_LARGE"));
	}

	@Test
	void createsATag() throws Exception {
		github.on("POST", "/repos/acme/shop/git/refs", 201, "{\"ref\":\"refs/tags/v1\"}");
		assertThat(client.createTag(token, REPO, "v1", "abc1234")).isEqualTo(TagResult.CREATED);
		JsonNode body = json.readTree(github.requests("POST", "/repos/acme/shop/git/refs").get(0).body());
		assertThat(body.get("ref").asString()).isEqualTo("refs/tags/v1");
		assertThat(body.get("sha").asString()).isEqualTo("abc1234");
	}

	@Test
	void anExistingTagAtTheSameCommitCountsAsDone() {
		github.on("POST", "/repos/acme/shop/git/refs", 422, "{\"message\":\"Reference already exists\"}")
			.on("GET", "/repos/acme/shop/git/ref/tags/v1", 200, "{\"object\":{\"sha\":\"abc1234\"}}");
		assertThat(client.createTag(token, REPO, "v1", "abc1234")).isEqualTo(TagResult.EXISTED);
	}

	@Test
	void anExistingTagAtAnotherCommitIsAConflict() {
		github.on("POST", "/repos/acme/shop/git/refs", 422, "{\"message\":\"Reference already exists\"}")
			.on("GET", "/repos/acme/shop/git/ref/tags/v1", 200, "{\"object\":{\"sha\":\"fff9999\"}}");
		assertThatThrownBy(() -> client.createTag(token, REPO, "v1", "abc1234"))
			.isInstanceOfSatisfying(GitHubException.class, ex -> assertThat(ex.code()).isEqualTo("CONFLICT"));
	}

	@Test
	void createsARelease() throws Exception {
		github.on("GET", "/repos/acme/shop/releases/tags/v1", 404, "{}")
			.on("POST", "/repos/acme/shop/releases", 201, "{\"html_url\":\"https://github.com/acme/shop/releases/tag/v1\"}");
		assertThat(client.createRelease(token, REPO, "v1", "Version 1", "Notes"))
			.isEqualTo("https://github.com/acme/shop/releases/tag/v1");
		JsonNode body = json.readTree(github.requests("POST", "/repos/acme/shop/releases").get(0).body());
		assertThat(body.get("tag_name").asString()).isEqualTo("v1");
		assertThat(body.get("name").asString()).isEqualTo("Version 1");
		assertThat(body.get("body").asString()).isEqualTo("Notes");
	}

	@Test
	void anExistingReleaseIsReused() {
		github.on("GET", "/repos/acme/shop/releases/tags/v1", 200,
				"{\"html_url\":\"https://github.com/acme/shop/releases/tag/v1\"}");
		assertThat(client.createRelease(token, REPO, "v1", "Version 1", "Notes"))
			.isEqualTo("https://github.com/acme/shop/releases/tag/v1");
		assertThat(github.requests("POST", "/repos/acme/shop/releases")).isEmpty();
	}

	@Test
	void readsRepositoryInfo() {
		github.on("GET", "/repos/acme/shop", 200, "{\"id\":42,\"default_branch\":\"main\",\"private\":true}");

		assertThat(client.repo(token, "acme", "shop")).isEqualTo(new RepoInfo(42, "main", true));
		assertThat(github.requests().get(0).authorization()).isEqualTo("Bearer ghs_secret");
	}

	@Test
	void createsABranchWithAnEmptyCommitOnTheBaseTree() throws Exception {
		github.on("GET", "/repos/acme/shop/git/ref/heads/main", 200, "{\"object\":{\"sha\":\"base1\"}}")
			.on("GET", "/repos/acme/shop/git/commits/base1", 200, "{\"sha\":\"base1\",\"tree\":{\"sha\":\"tree1\"}}")
			.on("POST", "/repos/acme/shop/git/commits", 201, "{\"sha\":\"new1\"}")
			.on("POST", "/repos/acme/shop/git/refs", 201, "{\"ref\":\"refs/heads/pb/abc-x\"}");

		String head = client.createBranchWithEmptyCommit(token, REPO, "main", "pb/abc-x", "Start: Add login");

		assertThat(head).isEqualTo("new1");
		JsonNode commit = json.readTree(github.requests("POST", "/repos/acme/shop/git/commits").get(0).body());
		assertThat(commit.get("tree").asString()).isEqualTo("tree1");
		assertThat(commit.get("parents").get(0).asString()).isEqualTo("base1");
		assertThat(commit.get("message").asString()).isEqualTo("Start: Add login");
		JsonNode ref = json.readTree(github.requests("POST", "/repos/acme/shop/git/refs").get(0).body());
		assertThat(ref.get("ref").asString()).isEqualTo("refs/heads/pb/abc-x");
		assertThat(ref.get("sha").asString()).isEqualTo("new1");
	}

	@Test
	void opensADraftPullRequest() throws Exception {
		github.on("POST", "/repos/acme/shop/pulls", 201, pullJson(5, "open", false, true, "new1"));

		PullRequest pr = client.openDraftPullRequest(token, REPO, "pb/abc-x", "main", "Add login", "Body");

		assertThat(pr).isEqualTo(new PullRequest(5, "https://github.com/acme/shop/pull/5", "open", false, true, "new1",
				null, "PR_node5"));
		JsonNode body = json.readTree(github.requests("POST", "/repos/acme/shop/pulls").get(0).body());
		assertThat(body.get("draft").asBoolean()).isTrue();
		assertThat(body.get("head").asString()).isEqualTo("pb/abc-x");
		assertThat(body.get("base").asString()).isEqualTo("main");
	}

	@Test
	void togglesDraftThroughGraphQl() {
		github.on("GET", "/repos/acme/shop/pulls/5", 200, pullJson(5, "open", false, true, "new1"))
			.on("POST", "/graphql", 200, "{\"data\":{}}");

		client.markReadyForReview(token, REPO, 5);
		client.convertToDraft(token, REPO, 5);

		List<FakeGitHub.Request> calls = github.requests("POST", "/graphql");
		assertThat(calls.get(0).body()).contains("markPullRequestReadyForReview").contains("PR_node5");
		assertThat(calls.get(1).body()).contains("convertPullRequestToDraft").contains("PR_node5");
	}

	@Test
	void aGraphQlErrorIsAFailure() {
		github.on("GET", "/repos/acme/shop/pulls/5", 200, pullJson(5, "open", false, true, "new1"))
			.on("POST", "/graphql", 200, "{\"errors\":[{\"message\":\"nope\"}]}");

		assertThatThrownBy(() -> client.markReadyForReview(token, REPO, 5)).isInstanceOf(GitHubException.class);
	}

	@Test
	void readsAMergedPullRequest() {
		github.on("GET", "/repos/acme/shop/pulls/5", 200, pullJson(5, "closed", true, false, "head9"));

		PullRequest pr = client.pullRequest(token, REPO, 5);

		assertThat(pr.merged()).isTrue();
		assertThat(pr.mergeCommitSha()).isEqualTo("merge9");
		assertThat(pr.headSha()).isEqualTo("head9");
	}

	@Test
	void commentsSetsStatusesAndListsChangedFiles() throws Exception {
		github.on("POST", "/repos/acme/shop/issues/5/comments", 201, "{}")
			.on("POST", "/repos/acme/shop/statuses/abc", 201, "{}")
			.on("GET", "/repos/acme/shop/pulls/5/files?per_page=100&page=1", 200,
					"[{\"filename\":\"src/a.ts\",\"status\":\"added\",\"additions\":3,\"deletions\":0}]")
			.on("GET", "/repos/acme/shop/pulls/5/files?per_page=100&page=2", 200, "[]")
			.on("GET", "/repos/acme/shop/git/ref/heads/pb/abc-x", 200, "{\"object\":{\"sha\":\"h1\"}}");

		client.comment(token, REPO, 5, "Please fix");
		client.setCommitStatus(token, REPO, "abc", "success", "project-brain/approval", "Approved in Project Brain");

		assertThat(json.readTree(github.requests("POST", "/repos/acme/shop/issues/5/comments").get(0).body())
			.get("body").asString()).isEqualTo("Please fix");
		JsonNode status = json.readTree(github.requests("POST", "/repos/acme/shop/statuses/abc").get(0).body());
		assertThat(status.get("state").asString()).isEqualTo("success");
		assertThat(status.get("context").asString()).isEqualTo("project-brain/approval");
		assertThat(client.changedFiles(token, REPO, 5)).containsExactly(new ChangedFile("src/a.ts", "added", 3, 0));
		assertThat(client.branchHead(token, REPO, "pb/abc-x")).isEqualTo("h1");
	}

	@Test
	void notFoundBecomesAGitHubException() {
		assertThatThrownBy(() -> client.repo(token, "acme", "missing"))
			.isInstanceOfSatisfying(GitHubException.class, ex -> {
				assertThat(ex.code()).isEqualTo("NOT_FOUND");
				assertThat(ex.getMessage()).doesNotContain("ghs_secret");
			});
	}

	@Test
	void forbiddenAndServerErrorsHaveTheirOwnCodes() {
		github.on("GET", "/repos/acme/locked", 403, "{}").on("GET", "/repos/acme/down", 502, "{}");

		assertThatThrownBy(() -> client.repo(token, "acme", "locked"))
			.isInstanceOfSatisfying(GitHubException.class, ex -> assertThat(ex.code()).isEqualTo("FORBIDDEN"));
		assertThatThrownBy(() -> client.repo(token, "acme", "down"))
			.isInstanceOfSatisfying(GitHubException.class, ex -> assertThat(ex.code()).isEqualTo("UNAVAILABLE"));
	}

	private static String pullJson(int number, String state, boolean merged, boolean draft, String head) {
		return "{\"number\":" + number + ",\"html_url\":\"https://github.com/acme/shop/pull/" + number + "\",\"state\":\""
				+ state + "\",\"merged\":" + merged + ",\"draft\":" + draft + ",\"head\":{\"sha\":\"" + head
				+ "\"},\"merge_commit_sha\":" + (merged ? "\"merge9\"" : "null") + ",\"node_id\":\"PR_node" + number
				+ "\"}";
	}

	private static final class MutableClock extends Clock {

		private Instant now;

		MutableClock(Instant now) {
			this.now = now;
		}

		void set(Instant now) {
			this.now = now;
		}

		@Override
		public ZoneOffset getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(java.time.ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return now;
		}

	}

}
