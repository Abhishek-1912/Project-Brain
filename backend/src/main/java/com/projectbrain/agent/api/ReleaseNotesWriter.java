package com.projectbrain.agent.api;

import java.util.List;
import java.util.UUID;

/** Rewrites release notes with one model call. */
public interface ReleaseNotesWriter {

	/**
	 * Uses the model of the organization's Project Manager agent, within the monthly budget, and records the call as an
	 * AI run. Nothing is saved to the release. Manages its own transactions; the current user must be able to manage
	 * projects.
	 */
	String improve(UUID orgId, UUID projectId, String releaseName, String draft, List<Item> items);

	record Item(String title, String summary) {
	}

}
