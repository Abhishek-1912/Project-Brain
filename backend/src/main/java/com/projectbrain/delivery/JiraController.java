package com.projectbrain.delivery;

import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class JiraController {

	private final JiraService jira;

	JiraController(JiraService jira) {
		this.jira = jira;
	}

	@GetMapping("/jira-connection")
	ConnectionView connection(@PathVariable UUID orgId) {
		return jira.connection(orgId);
	}

	@PutMapping("/jira-connection")
	ConnectionView connect(@PathVariable UUID orgId, @Valid @RequestBody ConnectRequest request) {
		return jira.connect(orgId, request);
	}

	@DeleteMapping("/jira-connection")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void disconnect(@PathVariable UUID orgId) {
		jira.disconnect(orgId);
	}

	@GetMapping("/projects/{projectId}/jira")
	ProjectLinkView projectLink(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return jira.projectLink(orgId, projectId);
	}

	@PutMapping("/projects/{projectId}/jira")
	ProjectLinkView linkProject(@PathVariable UUID orgId, @PathVariable UUID projectId,
			@Valid @RequestBody LinkRequest request) {
		return jira.linkProject(orgId, projectId, request.jiraProjectKey());
	}

	@PostMapping("/projects/{projectId}/jira/import")
	ImportResult importTickets(@PathVariable UUID orgId, @PathVariable UUID projectId) {
		return jira.importTickets(orgId, projectId);
	}

	@GetMapping("/tasks/{taskId}/jira")
	TaskJiraView forTask(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return jira.forTask(orgId, taskId);
	}

	@PostMapping("/tasks/{taskId}/jira/retry")
	TaskJiraView retry(@PathVariable UUID orgId, @PathVariable UUID taskId) {
		return jira.retry(orgId, taskId);
	}

	/** The API token is write-only: it is never returned. */
	record ConnectRequest(@NotBlank @Pattern(regexp = "https://[a-z0-9-]+\\.atlassian\\.net") String siteUrl,
			@NotBlank @Email @Size(max = 320) String accountEmail, @NotBlank @Size(max = 500) String apiToken) {

		@Override
		public String toString() {
			return "ConnectRequest[siteUrl=" + siteUrl + "]";
		}

	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record ConnectionView(boolean connected, boolean configured, String siteUrl, String accountEmail) {
	}

	record LinkRequest(@NotBlank @Pattern(regexp = "[A-Z][A-Z0-9_]{0,19}") String jiraProjectKey) {
	}

	record ProjectLinkView(String jiraProjectKey, boolean connected) {
	}

	record ImportResult(int created, int skipped) {
	}

	@JsonInclude(JsonInclude.Include.NON_NULL)
	record TaskJiraView(String key, String url, String lastError, boolean prLinked, boolean doneSynced) {
	}

}
