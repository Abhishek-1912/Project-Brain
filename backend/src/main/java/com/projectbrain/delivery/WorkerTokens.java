package com.projectbrain.delivery;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The GitHub token each worker holds, kept in memory only so it can be revoked the moment its run ends. Assumes one
 * backend instance; after a restart, a token left behind still expires within the hour.
 */
@Component
class WorkerTokens {

	private static final Logger log = LoggerFactory.getLogger(WorkerTokens.class);

	private final Map<UUID, InstallationToken> issued = new ConcurrentHashMap<>();

	private final GitHubClient github;

	WorkerTokens(GitHubClient github) {
		this.github = github;
	}

	void hold(UUID runId, InstallationToken token) {
		issued.put(runId, token);
	}

	void revoke(UUID runId) {
		InstallationToken token = issued.remove(runId);
		if (token == null) {
			return;
		}
		try {
			github.revokeToken(token);
		}
		catch (GitHubException ex) {
			log.warn("Could not revoke the GitHub token of run {}: {}", runId, ex.code());
		}
	}

}
