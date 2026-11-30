package com.projectbrain.delivery;

import com.projectbrain.delivery.api.PullRequestOpenedEvent;
import com.projectbrain.delivery.api.TaskDeliveredEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** Tells a ticket's Jira issue about its pull request and its Done. Failures are recorded on the task, never thrown. */
@Component
class JiraDeliveryListener {

	private final JiraService jira;

	JiraDeliveryListener(JiraService jira) {
		this.jira = jira;
	}

	@EventListener
	void pullRequestOpened(PullRequestOpenedEvent event) {
		jira.pullRequestOpened(event.orgId(), event.taskId(), event.number(), event.url());
	}

	@EventListener
	void delivered(TaskDeliveredEvent event) {
		jira.delivered(event.orgId(), event.taskId());
	}

}
