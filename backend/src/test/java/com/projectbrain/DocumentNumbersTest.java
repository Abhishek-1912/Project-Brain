package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.projectbrain.billing.api.DocumentNumbers;
import com.projectbrain.billing.api.DocumentNumbers.DocumentKind;
import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.support.CrmApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class DocumentNumbersTest extends CrmApiTestBase {

	private static final LocalDate DAY = LocalDate.of(2026, 12, 1);

	@Autowired
	private DocumentNumbers numbers;

	@Autowired
	private OrgTx orgTx;

	@Test
	void numbersRunInSequencePerKindAndYear() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		assertThat(next(owner, org, DocumentKind.INVOICE, DAY)).isEqualTo("INV-2026-0001");
		assertThat(next(owner, org, DocumentKind.INVOICE, DAY)).isEqualTo("INV-2026-0002");
		assertThat(next(owner, org, DocumentKind.QUOTATION, DAY)).isEqualTo("QUO-2026-0001");
		assertThat(next(owner, org, DocumentKind.INVOICE, LocalDate.of(2027, 1, 2))).isEqualTo("INV-2027-0001");
		UUID otherOwner = seedProfile();
		assertThat(next(otherOwner, seedOrg(otherOwner), DocumentKind.INVOICE, DAY)).isEqualTo("INV-2026-0001");
	}

	@Test
	void twoSendsAtOnceGetDifferentNumbers() throws Exception {
		UUID owner = seedProfile();
		UUID org = seedOrg(owner);
		ExecutorService pool = Executors.newFixedThreadPool(4);
		try {
			Callable<String> task = () -> next(owner, org, DocumentKind.INVOICE, DAY);
			List<Future<String>> results = pool.invokeAll(List.of(task, task, task, task));
			List<String> got = results.stream().map(f -> {
				try {
					return f.get();
				}
				catch (Exception ex) {
					throw new IllegalStateException(ex);
				}
			}).sorted().toList();
			assertThat(got).containsExactly("INV-2026-0001", "INV-2026-0002", "INV-2026-0003", "INV-2026-0004");
		}
		finally {
			pool.shutdownNow();
		}
	}

	private String next(UUID user, UUID org, DocumentKind kind, LocalDate day) {
		return orgTx.withOrgContext(user, org, () -> numbers.next(org, kind, day));
	}

}
