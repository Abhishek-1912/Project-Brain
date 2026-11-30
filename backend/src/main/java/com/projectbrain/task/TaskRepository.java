package com.projectbrain.task;

import java.util.Optional;
import java.util.UUID;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface TaskRepository extends JpaRepository<Task, UUID>, JpaSpecificationExecutor<Task> {

	Optional<Task> findByOrganizationIdAndId(UUID organizationId, UUID id);

	/** Holds the task until the transaction ends. */
	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select t from Task t where t.organizationId = :orgId and t.id = :id")
	Optional<Task> lockByOrganizationIdAndId(@Param("orgId") UUID orgId, @Param("id") UUID id);

}
