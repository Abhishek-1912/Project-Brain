package com.projectbrain.delivery;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

@Component
class HttpGitHubClient implements GitHubClient {

	static final String API_VERSION = "2022-11-28";

	private static final int MAX_CHANGED_FILES = 300;

	private final HttpClient http = HttpClient.newBuilder()
		.version(HttpClient.Version.HTTP_1_1)
		.connectTimeout(Duration.ofSeconds(5))
		.build();

	private final GitHubProperties properties;

	private final JsonMapper json;

	HttpGitHubClient(GitHubProperties properties, JsonMapper json) {
		this.properties = properties;
		this.json = json;
	}

	@Override
	public RepoInfo repo(InstallationToken token, String owner, String name) {
		JsonNode repo = send(token, "GET", "/repos/" + seg(owner) + "/" + seg(name), null);
		return new RepoInfo(repo.get("id").asLong(), repo.get("default_branch").asString(),
				repo.get("private").asBoolean());
	}

	@Override
	public String createBranchWithEmptyCommit(InstallationToken token, RepoRef repo, String fromBranch,
			String newBranch, String message) {
		String base = branchHead(token, repo, fromBranch);
		JsonNode baseCommit = send(token, "GET", path(repo, "/git/commits/" + seg(base)), null);
		ObjectNode commit = json.createObjectNode();
		commit.put("message", message);
		commit.put("tree", baseCommit.get("tree").get("sha").asString());
		commit.putArray("parents").add(base);
		String head = send(token, "POST", path(repo, "/git/commits"), commit).get("sha").asString();
		ObjectNode ref = json.createObjectNode();
		ref.put("ref", "refs/heads/" + newBranch);
		ref.put("sha", head);
		send(token, "POST", path(repo, "/git/refs"), ref);
		return head;
	}

	@Override
	public PullRequest openDraftPullRequest(InstallationToken token, RepoRef repo, String head, String base,
			String title, String body) {
		ObjectNode request = json.createObjectNode();
		request.put("title", title);
		request.put("head", head);
		request.put("base", base);
		request.put("body", body);
		request.put("draft", true);
		return pull(send(token, "POST", path(repo, "/pulls"), request));
	}

	@Override
	public PullRequest pullRequest(InstallationToken token, RepoRef repo, int number) {
		return pull(send(token, "GET", path(repo, "/pulls/" + number), null));
	}

	@Override
	public void markReadyForReview(InstallationToken token, RepoRef repo, int number) {
		graphql(token, "mutation($id: ID!) { markPullRequestReadyForReview(input: {pullRequestId: $id}) "
				+ "{ pullRequest { id } } }", pullRequest(token, repo, number).nodeId());
	}

	@Override
	public void convertToDraft(InstallationToken token, RepoRef repo, int number) {
		graphql(token, "mutation($id: ID!) { convertPullRequestToDraft(input: {pullRequestId: $id}) "
				+ "{ pullRequest { id } } }", pullRequest(token, repo, number).nodeId());
	}

	@Override
	public void comment(InstallationToken token, RepoRef repo, int number, String body) {
		ObjectNode request = json.createObjectNode();
		request.put("body", body);
		send(token, "POST", path(repo, "/issues/" + number + "/comments"), request);
	}

	@Override
	public void setCommitStatus(InstallationToken token, RepoRef repo, String sha, String state, String context,
			String description) {
		ObjectNode request = json.createObjectNode();
		request.put("state", state);
		request.put("context", context);
		request.put("description", description);
		send(token, "POST", path(repo, "/statuses/" + seg(sha)), request);
	}

	@Override
	public List<ChangedFile> changedFiles(InstallationToken token, RepoRef repo, int number) {
		List<ChangedFile> files = new ArrayList<>();
		for (int page = 1; files.size() < MAX_CHANGED_FILES; page++) {
			JsonNode batch = send(token, "GET", path(repo, "/pulls/" + number + "/files?per_page=100&page=" + page), null);
			if (batch.isEmpty()) {
				break;
			}
			for (JsonNode file : batch) {
				if (files.size() < MAX_CHANGED_FILES) {
					files.add(new ChangedFile(file.get("filename").asString(), file.get("status").asString(),
							file.get("additions").asInt(), file.get("deletions").asInt()));
				}
			}
		}
		return files;
	}

	@Override
	public String branchHead(InstallationToken token, RepoRef repo, String branch) {
		String ref = Stream.of(branch.split("/")).map(HttpGitHubClient::seg).collect(Collectors.joining("/"));
		return send(token, "GET", path(repo, "/git/ref/heads/" + ref), null).get("object").get("sha").asString();
	}

	@Override
	public java.util.Optional<PullRequest> findOpenPullRequest(InstallationToken token, RepoRef repo, String branch) {
		JsonNode pulls = send(token, "GET", path(repo, "/pulls?head=" + seg(repo.owner() + ":" + branch) + "&state=open"),
				null);
		return pulls.isEmpty() ? java.util.Optional.empty() : java.util.Optional.of(pull(pulls.get(0)));
	}

	@Override
	public void revokeToken(InstallationToken token) {
		send(token, "DELETE", "/installation/token", null);
	}

	@Override
	public void dispatchWorkflow(InstallationToken token, RepoRef repo, String workflowFile, String ref,
			java.util.Map<String, String> inputs) {
		ObjectNode request = json.createObjectNode();
		request.put("ref", ref);
		ObjectNode values = request.putObject("inputs");
		inputs.forEach(values::put);
		send(token, "POST", path(repo, "/actions/workflows/" + seg(workflowFile) + "/dispatches"), request);
	}

	@Override
	public java.util.Optional<WorkflowRun> findWorkflowRun(InstallationToken token, RepoRef repo, String workflowFile,
			String title) {
		JsonNode runs = send(token, "GET",
				path(repo, "/actions/workflows/" + seg(workflowFile) + "/runs?event=workflow_dispatch&per_page=50"), null);
		for (JsonNode run : runs.path("workflow_runs")) {
			if (title.equals(run.path("display_title").asString(""))) {
				return java.util.Optional.of(new WorkflowRun(run.get("id").asLong(), run.path("status").asString("")));
			}
		}
		return java.util.Optional.empty();
	}

	@Override
	public void cancelWorkflowRun(InstallationToken token, RepoRef repo, long runId) {
		send(token, "POST", path(repo, "/actions/runs/" + runId + "/cancel"), null);
	}

	private void graphql(InstallationToken token, String query, String nodeId) {
		ObjectNode request = json.createObjectNode();
		request.put("query", query);
		request.putObject("variables").put("id", nodeId);
		JsonNode reply = send(token, "POST", "/graphql", request);
		if (reply.has("errors") && !reply.get("errors").isEmpty()) {
			throw new GitHubException(200, "CONFLICT");
		}
	}

	private static PullRequest pull(JsonNode pr) {
		JsonNode mergeSha = pr.get("merge_commit_sha");
		return new PullRequest(pr.get("number").asInt(), pr.get("html_url").asString(), pr.get("state").asString(),
				pr.path("merged").asBoolean(false), pr.path("draft").asBoolean(false), pr.get("head").get("sha").asString(),
				mergeSha == null || mergeSha.isNull() ? null : mergeSha.asString(), pr.get("node_id").asString());
	}

	private static String path(RepoRef repo, String rest) {
		return "/repos/" + seg(repo.owner()) + "/" + seg(repo.name()) + rest;
	}

	private static String seg(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
	}

	@Override
	public List<ChangedFile> compare(InstallationToken token, RepoRef repo, String baseSha, String headSha) {
		JsonNode files = send(token, "GET", path(repo, "/compare/" + seg(baseSha) + "..." + seg(headSha)), null)
			.path("files");
		// GitHub lists at most this many, so a full list may be missing files.
		if (files.size() >= MAX_CHANGED_FILES) {
			throw new GitHubException(200, "TOO_LARGE");
		}
		List<ChangedFile> changed = new ArrayList<>();
		for (JsonNode file : files) {
			String status = file.get("status").asString();
			changed.add(new ChangedFile(file.get("filename").asString(), status, file.path("additions").asInt(),
					file.path("deletions").asInt()));
			// A rename also removes the old path.
			if ("renamed".equals(status) && file.hasNonNull("previous_filename")) {
				changed.add(new ChangedFile(file.get("previous_filename").asString(), "removed", 0, 0));
			}
		}
		return changed;
	}

	@Override
	public TagResult createTag(InstallationToken token, RepoRef repo, String tag, String sha) {
		ObjectNode request = json.createObjectNode().put("ref", "refs/tags/" + tag).put("sha", sha);
		try {
			send(token, "POST", path(repo, "/git/refs"), request);
			return TagResult.CREATED;
		}
		catch (GitHubException ex) {
			if (!"CONFLICT".equals(ex.code())) {
				throw ex;
			}
			String existing = send(token, "GET", path(repo, "/git/ref/tags/" + seg(tag)), null).get("object")
				.get("sha")
				.asString();
			if (!existing.equals(sha)) {
				throw new GitHubException(409, "CONFLICT");
			}
			return TagResult.EXISTED;
		}
	}

	@Override
	public String createRelease(InstallationToken token, RepoRef repo, String tag, String name, String body) {
		try {
			return send(token, "GET", path(repo, "/releases/tags/" + seg(tag)), null).get("html_url").asString();
		}
		catch (GitHubException ex) {
			if (!"NOT_FOUND".equals(ex.code())) {
				throw ex;
			}
		}
		ObjectNode request = json.createObjectNode().put("tag_name", tag).put("name", name).put("body", body);
		return send(token, "POST", path(repo, "/releases"), request).get("html_url").asString();
	}

	private JsonNode send(InstallationToken token, String method, String path, JsonNode body) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(properties.apiUrl() + path))
			.timeout(Duration.ofSeconds(30))
			.header("Authorization", "Bearer " + token.token())
			.header("Accept", "application/vnd.github+json")
			.header("X-GitHub-Api-Version", API_VERSION);
		builder = body == null ? builder.method(method, HttpRequest.BodyPublishers.noBody())
				: builder.header("Content-Type", "application/json")
					.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
		HttpResponse<String> response;
		try {
			response = http.send(builder.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}
		catch (IOException ex) {
			throw new GitHubException(0, "UNAVAILABLE");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new GitHubException(0, "UNAVAILABLE");
		}
		if (response.statusCode() / 100 != 2) {
			throw GitHubException.fromStatus(response.statusCode());
		}
		String text = response.body();
		return text == null || text.isBlank() ? json.createObjectNode() : json.readTree(text);
	}

}
