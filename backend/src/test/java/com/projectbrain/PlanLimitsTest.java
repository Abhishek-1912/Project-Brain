package com.projectbrain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.projectbrain.organization.api.OrgTx;
import com.projectbrain.plans.api.PlanLimits;
import com.projectbrain.plans.api.PlanLimits.Limit;
import com.projectbrain.shared.web.ConflictException;
import com.projectbrain.support.PlansApiTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class PlanLimitsTest extends PlansApiTestBase {

	@Autowired
	private PlanLimits limits;

	@Autowired
	private OrgTx orgTx;

	@Autowired
	private JdbcClient jdbc;

	private void require(Org o, Limit limit) {
		orgTx.withOrgContext(o.owner(), o.id(), () -> {
			limits.require(o.id(), limit);
			return null;
		});
	}

	private Org starterWithProjects(int projects, int allowed) throws Exception {
		Org o = org();
		seedSubscription(o, "STARTER", "ACTIVE", null);
		setOverrides(o, "{\"projects\": " + allowed + "}");
		for (int i = 0; i < projects; i++) {
			seedProject(o.id(), o.owner(), "ACTIVE");
		}
		return o;
	}

	@Test
	void belowTheLimitIsAllowedAndAtTheLimitIsRefusedWithTheExactMessage() throws Exception {
		Org below = starterWithProjects(2, 3);
		assertThatCode(() -> require(below, Limit.PROJECTS)).doesNotThrowAnyException();
		Org at = starterWithProjects(3, 3);
		assertThatThrownBy(() -> require(at, Limit.PROJECTS)).isInstanceOfSatisfying(ConflictException.class, ex -> {
			assertThat(ex.code()).isEqualTo("PLAN_LIMIT_REACHED");
			assertThat(ex.getMessage()).isEqualTo("Your plan allows 3 projects. Ask the platform owner to change your plan.");
			assertThat(ex.properties()).containsEntry("limit", "projects").containsEntry("used", 3L);
		});
	}

	@Test
	void archivedProjectsDoNotCount() throws Exception {
		Org o = starterWithProjects(2, 2);
		seedProject(o.id(), o.owner(), "ARCHIVED");
		assertThatThrownBy(() -> require(o, Limit.PROJECTS)).isInstanceOf(ConflictException.class);
		execute("UPDATE brain.projects SET status = 'ARCHIVED' WHERE id = (SELECT id FROM brain.projects "
				+ "WHERE organization_id = ? AND status = 'ACTIVE' LIMIT 1)", o.id());
		assertThatCode(() -> require(o, Limit.PROJECTS)).doesNotThrowAnyException();
	}

	@Test
	void unlimitedInternalAndNoRowAreNeverRefused() throws Exception {
		Org internal = org();
		seedSubscription(internal, "INTERNAL", "ACTIVE", null);
		Org none = org();
		Org nullOverride = starterWithProjects(5, 1);
		setOverrides(nullOverride, "{\"projects\": null}");
		for (Org o : new Org[] { internal, none, nullOverride }) {
			for (int i = 0; i < 4; i++) {
				seedProject(o.id(), o.owner(), "ACTIVE");
			}
			assertThatCode(() -> require(o, Limit.PROJECTS)).doesNotThrowAnyException();
			if (o != nullOverride) {
				assertThatCode(() -> require(o, Limit.MEMBERS)).doesNotThrowAnyException();
			}
		}
	}

	@Test
	void theDocumentSizeCheckAddsTheNewFileToWhatIsUsed() throws Exception {
		Org o = org();
		seedSubscription(o, "STARTER", "ACTIVE", null);
		setOverrides(o, "{\"storageMb\": 1}");
		seedDocument(o, seedProject(o.id(), o.owner(), "ACTIVE"), 600000);
		assertThatThrownBy(() -> orgTx.withOrgContext(o.owner(), o.id(), () -> {
			limits.requireStorage(o.id(), 500000);
			return null;
		})).isInstanceOfSatisfying(ConflictException.class,
				ex -> assertThat(ex.getMessage()).isEqualTo("Your plan allows 1 MB of documents. Ask the platform owner to change your plan."));
		assertThatCode(() -> orgTx.withOrgContext(o.owner(), o.id(), () -> {
			limits.requireStorage(o.id(), 400000);
			return null;
		})).doesNotThrowAnyException();
	}

	@Test
	void twoRequestsForTheLastSlotLetExactlyOnePass() throws Exception {
		Org o = starterWithProjects(2, 3);
		ExecutorService pool = Executors.newFixedThreadPool(2);
		try {
			Callable<Boolean> claim = () -> orgTx.withOrgContext(o.owner(), o.id(), () -> {
				try {
					limits.require(o.id(), Limit.PROJECTS);
				}
				catch (ConflictException ex) {
					return false;
				}
				jdbc.sql("INSERT INTO brain.projects (id, organization_id, name, status, created_by) "
						+ "VALUES (:id, :org, :name, 'ACTIVE', :by)")
					.param("id", UUID.randomUUID())
					.param("org", o.id())
					.param("name", "Race " + UUID.randomUUID())
					.param("by", o.owner())
					.update();
				try {
					Thread.sleep(300);
				}
				catch (InterruptedException ex) {
					Thread.currentThread().interrupt();
				}
				return true;
			});
			List<Future<Boolean>> results = pool.invokeAll(List.of(claim, claim));
			List<Boolean> outcomes = new ArrayList<>();
			for (Future<Boolean> f : results) {
				outcomes.add(f.get());
			}
			assertThat(outcomes).containsExactlyInAnyOrder(true, false);
		}
		finally {
			pool.shutdownNow();
		}
		assertThat(countRows("SELECT count(*) FROM brain.projects WHERE organization_id = ?", o.id())).isEqualTo(3);
	}

}
