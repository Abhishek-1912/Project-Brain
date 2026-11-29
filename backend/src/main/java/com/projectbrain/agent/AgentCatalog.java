package com.projectbrain.agent;

import java.util.List;

/** The fixed values an agent setup is made of. The database enforces the same lists. */
final class AgentCatalog {

	/** Read-only MCP tools. Write tools and ask_project, which spends on its own model call, are never offered. */
	static final List<String> TOOLS = List.of("list_projects", "search_knowledge", "get_architecture", "list_stories",
			"list_tasks", "list_job_roles", "list_notes");

	static final String OUTPUT_KIND_PATTERN = "PLAN|DRAFT_CODE|TEST_CASES|DESIGN_NOTES|RELEASE_STEPS|TASK_BREAKDOWN|DOCUMENT";

	static final String CUSTOM_KEY_PATTERN = "CUSTOM_[A-Z0-9_]{1,40}";

	static final int DEFAULT_MAX_TOKENS = 60_000;

	static final String DEFAULT_MAX_COST_USD = "0.50";

	static final int DEFAULT_MAX_STEPS = 20;

	private AgentCatalog() {
	}

}
