package com.projectbrain.delivery;

import java.util.UUID;
import java.util.function.Supplier;

import com.projectbrain.delivery.GitHubAppTokens.InstallationToken;
import com.projectbrain.delivery.GitHubClient.RepoRef;
import com.projectbrain.delivery.api.ReleasePublisher;
import com.projectbrain.delivery.api.RepositoryReader;
import com.projectbrain.delivery.api.RepositoryReader.LinkedRepository;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.organization.api.Permission;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class GitHubReleasePublisher implements ReleasePublisher {

	private static final String FAILED = "GitHub could not publish the release. Try again.";

	private static final Logger log = LoggerFactory.getLogger(GitHubReleasePublisher.class);

	private final OrgTx orgTx;

	private final RepositoryReader repositories;

	private final GitHubAppTokens tokens;

	private final GitHubClient github;

	GitHubReleasePublisher(OrgTx orgTx, RepositoryReader repositories, GitHubAppTokens tokens, GitHubClient github) {
		this.orgTx = orgTx;
		this.repositories = repositories;
		this.tokens = tokens;
		this.github = github;
	}

	@Override
	public String defaultBranchHead(UUID orgId, UUID projectId) {
		LinkedRepository repo = repository(orgId, projectId);
		return safely(() -> github.branchHead(token(repo), ref(repo), repo.defaultBranch()));
	}

	@Override
	public String publish(UUID orgId, UUID projectId, String tag, String name, String notes, String sha) {
		LinkedRepository repo = repository(orgId, projectId);
		InstallationToken token = safely(() -> token(repo));
		try {
			github.createTag(token, ref(repo), tag, sha);
		}
		catch (GitHubException ex) {
			throw new PublishException("CONFLICT".equals(ex.code())
					? "The tag " + tag + " already exists at another commit." : FAILED);
		}
		return safely(() -> github.createRelease(token, ref(repo), tag, name, notes));
	}

	private LinkedRepository repository(UUID orgId, UUID projectId) {
		return orgTx.inOrg(orgId, Permission.VIEW, () -> repositories.find(orgId, projectId))
			.orElseThrow(() -> new PublishException("No GitHub repository is linked to this project."));
	}

	private InstallationToken token(LinkedRepository repo) {
		return tokens.installationToken(repo.installationId(), repo.repoId(), CodingRunService.SPRING_PERMISSIONS);
	}

	private static RepoRef ref(LinkedRepository repo) {
		return new RepoRef(repo.owner(), repo.name());
	}

	private static <T> T safely(Supplier<T> call) {
		try {
			return call.get();
		}
		catch (RuntimeException ex) {
			log.warn("Could not publish a release: {}", ex.getClass().getSimpleName());
			throw new PublishException(FAILED);
		}
	}

}
