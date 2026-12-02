package com.projectbrain.plans;

import java.util.UUID;

import com.projectbrain.organization.api.OrganizationInitializer;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Every new organization starts on the STARTER plan as a trial of the platform's trial days. */
@Component
class SubscriptionInitializer implements OrganizationInitializer {

	private final JdbcClient jdbc;

	SubscriptionInitializer(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public void initialize(UUID orgId) {
		jdbc.sql("""
				INSERT INTO brain.organization_subscriptions (organization_id, plan_key, status, trial_ends_at)
				SELECT :orgId, 'STARTER', 'TRIAL', now() + make_interval(days => s.trial_days)
				FROM brain.platform_public_settings() s
				""").param("orgId", orgId).update();
	}

}
