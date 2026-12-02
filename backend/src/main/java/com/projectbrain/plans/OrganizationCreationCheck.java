package com.projectbrain.plans;

import java.util.UUID;

import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.plans.api.OrganizationCreation;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.shared.web.ForbiddenException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class OrganizationCreationCheck implements OrganizationCreation {

	private final JdbcClient jdbc;

	private final OrgTx orgTx;

	OrganizationCreationCheck(JdbcClient jdbc, OrgTx orgTx) {
		this.jdbc = jdbc;
		this.orgTx = orgTx;
	}

	@Override
	public void requireAllowed(UUID userId) {
		orgTx.asUser(() -> {
			// Two creations by one person at once take turns: the lock lasts until the creating transaction commits.
			jdbc.sql("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtext(:user))) locked")
				.param("user", userId.toString())
				.query(Integer.class)
				.single();
			boolean operator = Boolean.TRUE.equals(jdbc.sql("SELECT brain.platform_is_operator()").query(Boolean.class).single());
			if (operator) {
				return null;
			}
			var settings = jdbc.sql("SELECT organizations_open, max_trial_orgs_per_user FROM brain.platform_public_settings()")
				.query((rs, i) -> new Object[] { rs.getBoolean(1), rs.getInt(2) })
				.single();
			if (!(Boolean) settings[0]) {
				throw new ForbiddenException("New organizations are not being opened right now.", "ORGANIZATIONS_CLOSED");
			}
			int trials = jdbc.sql("SELECT brain.trial_organizations_created_by(:user)")
				.param("user", userId)
				.query(Integer.class)
				.single();
			if (trials >= (Integer) settings[1]) {
				throw new ConflictException(
						"You already have a trial organization. Ask the platform owner to move it to a paid plan before creating another.", "TRIAL_LIMIT");
			}
			return null;
		});
	}

}
