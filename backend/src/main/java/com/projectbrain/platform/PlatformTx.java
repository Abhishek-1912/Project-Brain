package com.projectbrain.platform;

import java.util.function.Supplier;

import com.projectbrain.identity.api.CurrentUserProvider;
import com.projectbrain.shared.web.NotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs console work in one transaction. It sets the signed-in user and never an organization, so organization tables
 * show nothing and only the console functions, which check the operator again, can reach platform data.
 */
@Component
class PlatformTx {

	private final TransactionTemplate transactions;

	private final JdbcClient jdbc;

	private final CurrentUserProvider currentUser;

	PlatformTx(PlatformTransactionManager transactionManager, JdbcClient jdbc, CurrentUserProvider currentUser) {
		this.transactions = new TransactionTemplate(transactionManager);
		this.jdbc = jdbc;
		this.currentUser = currentUser;
	}

	/** Refuses with 404 unless the signed-in user is a platform operator. */
	<T> T asOperator(Supplier<T> work) {
		String user = currentUser.get().id().toString();
		return transactions.execute(status -> {
			jdbc.sql("SELECT set_config('app.current_user_id', :userId, true), set_config('app.current_org_id', '', true), "
					+ "set_config('app.current_client_id', '', true)")
				.param("userId", user)
				.query((row, n) -> row.getString(1))
				.single();
			if (!Boolean.TRUE.equals(jdbc.sql("SELECT brain.platform_is_operator()").query(Boolean.class).single())) {
				throw new NotFoundException("Not found.");
			}
			return work.get();
		});
	}

}
