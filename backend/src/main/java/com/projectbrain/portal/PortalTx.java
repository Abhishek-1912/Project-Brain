package com.projectbrain.portal;

import java.util.UUID;
import java.util.function.Supplier;

import com.projectbrain.identity.api.CurrentUserProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Runs portal work in one transaction. It sets the signed-in user and, inside a client, the current client, but never
 * the organization: every organization table then shows the portal nothing, whatever the code asks for.
 */
@Component
class PortalTx {

	private final TransactionTemplate transactions;

	private final JdbcClient jdbc;

	private final CurrentUserProvider currentUser;

	PortalTx(PlatformTransactionManager transactionManager, JdbcClient jdbc, CurrentUserProvider currentUser) {
		this.transactions = new TransactionTemplate(transactionManager);
		this.jdbc = jdbc;
		this.currentUser = currentUser;
	}

	/** Only the signed-in user is set: for accepting an invite and listing the user's portal clients. */
	<T> T asUser(Supplier<T> work) {
		UUID user = currentUser.get().id();
		return transactions.execute(status -> {
			setContext(user, "");
			return work.get();
		});
	}

	private void setContext(UUID userId, String clientId) {
		jdbc.sql("SELECT set_config('app.current_user_id', :userId, true), set_config('app.current_org_id', '', true), "
				+ "set_config('app.current_client_id', :clientId, true)")
			.param("userId", userId.toString())
			.param("clientId", clientId)
			.query((row, n) -> row.getString(1))
			.single();
	}

}
