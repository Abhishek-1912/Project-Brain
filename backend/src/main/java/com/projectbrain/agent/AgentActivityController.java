package com.projectbrain.agent;

import java.util.List;
import java.util.UUID;

import com.projectbrain.agent.AgentActivityQueries.ActivityRow;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}")
class AgentActivityController {

	private final AgentActivityQueries activity;

	AgentActivityController(AgentActivityQueries activity) {
		this.activity = activity;
	}

	@GetMapping("/agent-activity")
	List<ActivityRow> activity(@PathVariable UUID orgId) {
		return activity.list(orgId);
	}

}
