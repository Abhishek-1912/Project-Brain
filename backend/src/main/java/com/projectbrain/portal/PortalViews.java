package com.projectbrain.portal;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/** What the portal, and the team's Client tab, show of scope versions and release acceptances. */
final class PortalViews {

	private PortalViews() {
	}

	record PortalProject(UUID projectId, String name, String status, int storiesTotal, int storiesDone) {
	}

	record PortalProjectDetail(PortalProject project, List<ScopeVersionView> scopeVersions,
			List<ReleaseAcceptanceView> releases) {
	}

	/** A frozen scope version. The stories are the copy made when it was sent. */
	record ScopeVersionView(UUID id, int number, String summary, JsonNode stories, String status,
			OffsetDateTime sentAt, String decidedByName, OffsetDateTime decidedAt, String decisionComment) {
	}

	/** A signed-off release sent to the client, with the name and notes copied when it was sent. */
	record ReleaseAcceptanceView(UUID id, String releaseName, String releaseNotes, OffsetDateTime signedOffAt,
			String status, OffsetDateTime sentAt, String decidedByName, OffsetDateTime decidedAt,
			String decisionComment) {
	}

}
