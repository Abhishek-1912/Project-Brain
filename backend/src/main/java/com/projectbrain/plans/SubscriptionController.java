package com.projectbrain.plans;

import java.util.UUID;

import com.projectbrain.plans.SubscriptionService.SubscriptionView;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/organizations/{orgId}/subscription")
class SubscriptionController {

	private final SubscriptionService subscriptions;

	SubscriptionController(SubscriptionService subscriptions) {
		this.subscriptions = subscriptions;
	}

	@GetMapping
	SubscriptionView get(@PathVariable UUID orgId) {
		return subscriptions.view(orgId);
	}

}
