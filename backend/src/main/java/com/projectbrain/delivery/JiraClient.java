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
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Jira Cloud REST API v3, signed in with an account email and API token. */
@Component
class JiraClient {

	record Credentials(String siteUrl, String email, String token) {

		@Override
		public String toString() {
			return "Credentials[siteUrl=" + siteUrl + "]";
		}

	}

	/** issueType and priority are Jira's names, empty when the ticket has none. */
	record Issue(String key, String summary, String description, String issueType, String priority) {
	}

	record Transition(String id, String category) {
	}

	private static final int MAX_ISSUES = 200;

	private final HttpClient http = HttpClient.newBuilder()
		.version(HttpClient.Version.HTTP_1_1)
		.connectTimeout(Duration.ofSeconds(5))
		.build();

	private final JsonMapper json;

	private final String baseUrlOverride;

	JiraClient(JsonMapper json, @Value("${projectbrain.jira.base-url-override:}") String baseUrlOverride) {
		this.json = json;
		this.baseUrlOverride = baseUrlOverride == null ? "" : baseUrlOverride.strip();
	}

	void myself(Credentials credentials) {
		send(credentials, "GET", "/rest/api/3/myself", null);
	}

	void project(Credentials credentials, String key) {
		send(credentials, "GET", "/rest/api/3/project/" + encode(key), null);
	}

	/** Open issues of the project, oldest first, at most 200. */
	List<Issue> openIssues(Credentials credentials, String projectKey) {
		String jql = "project = " + projectKey + " AND statusCategory != Done ORDER BY created ASC";
		List<Issue> issues = new ArrayList<>();
		String next = null;
		do {
			String path = "/rest/api/3/search/jql?jql=" + encode(jql) + "&fields=summary,description,issuetype,priority&maxResults=100"
					+ (next == null ? "" : "&nextPageToken=" + encode(next));
			JsonNode page = send(credentials, "GET", path, null);
			for (JsonNode issue : page.path("issues")) {
				if (issues.size() < MAX_ISSUES) {
					JsonNode fields = issue.path("fields");
					issues.add(new Issue(issue.path("key").asString(), fields.path("summary").asString(""),
							flatten(fields.path("description")), fields.path("issuetype").path("name").asString(""),
							fields.path("priority").path("name").asString("")));
				}
			}
			next = page.path("isLast").asBoolean(true) ? null : page.path("nextPageToken").asString(null);
		}
		while (next != null && issues.size() < MAX_ISSUES);
		return issues;
	}

	void addLink(Credentials credentials, String issueKey, String url, String title) {
		ObjectNode body = json.createObjectNode();
		body.putObject("object").put("url", url).put("title", title);
		send(credentials, "POST", "/rest/api/3/issue/" + encode(issueKey) + "/remotelink", body);
	}

	Optional<String> doneTransition(Credentials credentials, String issueKey) {
		JsonNode answer = send(credentials, "GET", "/rest/api/3/issue/" + encode(issueKey) + "/transitions", null);
		for (JsonNode transition : answer.path("transitions")) {
			if ("done".equals(transition.path("to").path("statusCategory").path("key").asString(""))) {
				return Optional.of(transition.path("id").asString());
			}
		}
		return Optional.empty();
	}

	void transition(Credentials credentials, String issueKey, String transitionId) {
		ObjectNode body = json.createObjectNode();
		body.putObject("transition").put("id", transitionId);
		send(credentials, "POST", "/rest/api/3/issue/" + encode(issueKey) + "/transitions", body);
	}

	void comment(Credentials credentials, String issueKey, String text) {
		ObjectNode body = json.createObjectNode();
		ObjectNode doc = body.putObject("body").put("type", "doc").put("version", 1);
		doc.putArray("content").addObject().put("type", "paragraph").putArray("content").addObject()
			.put("type", "text").put("text", text);
		send(credentials, "POST", "/rest/api/3/issue/" + encode(issueKey) + "/comment", body);
	}

	/** Atlassian document format as plain text: the text of each paragraph, one per line. */
	static String flatten(JsonNode document) {
		if (document == null || document.isNull() || document.isMissingNode()) {
			return "";
		}
		if (document.isString()) {
			return document.asString();
		}
		List<String> blocks = new ArrayList<>();
		for (JsonNode block : document.path("content")) {
			StringBuilder line = new StringBuilder();
			collect(block, line);
			if (!line.isEmpty()) {
				blocks.add(line.toString());
			}
		}
		return String.join("\n", blocks);
	}

	private static void collect(JsonNode node, StringBuilder out) {
		if ("text".equals(node.path("type").asString("")) && node.has("text")) {
			out.append(node.path("text").asString(""));
		}
		for (JsonNode child : node.path("content")) {
			collect(child, out);
		}
	}

	private JsonNode send(Credentials credentials, String method, String path, JsonNode body) {
		String base = baseUrlOverride.isEmpty() ? credentials.siteUrl() : baseUrlOverride;
		String basic = Base64.getEncoder()
			.encodeToString((credentials.email() + ":" + credentials.token()).getBytes(StandardCharsets.UTF_8));
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base + path))
			.timeout(Duration.ofSeconds(15))
			.header("Authorization", "Basic " + basic)
			.header("Accept", "application/json");
		request = body == null ? request.method(method, HttpRequest.BodyPublishers.noBody())
				: request.header("Content-Type", "application/json")
					.method(method, HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
		HttpResponse<String> response;
		try {
			response = http.send(request.build(), HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}
		catch (IOException ex) {
			throw new JiraException("UNAVAILABLE");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new JiraException("UNAVAILABLE");
		}
		int status = response.statusCode();
		if (status == 401 || status == 403) {
			throw new JiraException("UNAUTHORIZED");
		}
		if (status == 404) {
			throw new JiraException("NOT_FOUND");
		}
		if (status / 100 != 2) {
			throw new JiraException("UNAVAILABLE");
		}
		String text = response.body();
		return text == null || text.isBlank() ? json.createObjectNode() : json.readTree(text);
	}

	private static String encode(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

}
