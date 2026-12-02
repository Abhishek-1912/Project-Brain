package com.projectbrain.billing;

import java.util.function.Supplier;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A transaction for recording a gateway payment. It sets no user, organization or client, only the gateway order id,
 * so the database functions see just that one payment order, its invoice and its payments.
 */
@Component
class GatewayTx {

	private final TransactionTemplate transactions;

	private final JdbcClient jdbc;

	GatewayTx(PlatformTransactionManager transactionManager, JdbcClient jdbc) {
		this.transactions = new TransactionTemplate(transactionManager);
		this.transactions.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
		this.jdbc = jdbc;
	}

	<T> T withOrder(String gatewayOrderId, Supplier<T> work) {
		return transactions.execute(status -> {
			jdbc.sql("SELECT set_config('app.current_user_id', '', true), set_config('app.current_org_id', '', true), "
					+ "set_config('app.current_client_id', '', true), "
					+ "set_config('app.current_gateway_order_id', :orderId, true)")
				.param("orderId", gatewayOrderId)
				.query((row, n) -> row.getString(1))
				.single();
			return work.get();
		});
	}

}
