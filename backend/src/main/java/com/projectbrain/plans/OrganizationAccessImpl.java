package com.projectbrain.plans;

import java.util.UUID;

import com.projectbrain.plans.api.OrganizationAccess;
import com.projectbrain.shared.web.ForbiddenException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class OrganizationAccessImpl implements OrganizationAccess {

	static final String CODE = "ORGANIZATION_READ_ONLY";

	static final String MESSAGE = "This organization's plan is not active. You can view your data but not change it. "
			+ "Ask the platform owner.";

	private final JdbcClient jdbc;

	OrganizationAccessImpl(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public boolean writable(UUID orgId) {
		return jdbc.sql("SELECT brain.organization_writable(:orgId)").param("orgId", orgId).query(Boolean.class).single();
	}

	@Override
	public void requireWritable(UUID orgId) {
		if (!writable(orgId)) {
			throw new ForbiddenException(MESSAGE, CODE);
		}
	}

}
