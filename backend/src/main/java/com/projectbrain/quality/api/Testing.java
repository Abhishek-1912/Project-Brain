package com.projectbrain.quality.api;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Testing rounds as other modules see them. Every method must run inside an organization transaction. */
public interface Testing {

	/** Opens the next round, copying the previous round's cases with their results reset. */
	UUID openRound(UUID orgId, UUID projectId, UUID taskId, String testedSha);

	/** Cancels the task's open round, if any, audited in the actor's name. */
	void cancelOpenRound(UUID orgId, UUID taskId, UUID actor);

	Optional<RoundView> latest(UUID orgId, UUID taskId);

	Optional<RoundView> lastPassed(UUID orgId, UUID taskId);

	/** The task's open round. */
	Optional<RoundView> open(UUID orgId, UUID taskId);

	/** Notes the QA run working on the round. */
	void linkQaRun(UUID orgId, UUID roundId, UUID runId);

	/**
	 * Before a QA run starts on the pull request at this head: moves the tested commit there and notes where the check of
	 * the run's changes must start. True when nothing was already waiting to be checked.
	 */
	boolean startQaCheck(UUID orgId, UUID taskId, String headSha);

	/** The QA changes on the round have been checked. With a commit, it also becomes the tested one. */
	void qaChecked(UUID orgId, UUID roundId, String testedSha);

	/** Moves the open round's tested commit. Does nothing without an open round. */
	void updateTestedSha(UUID orgId, UUID taskId, String sha);

	/** The QA agent's results: replaces the agent's cases, keeps people's, and moves the tested commit. */
	void recordQaResult(UUID orgId, UUID roundId, UUID runId, String newHeadSha, AutomatedResults results,
			List<NewCase> cases);

	/** Fails the round without a sign-off, in the name of the person who started the QA run. */
	void failByAgent(UUID orgId, UUID roundId, UUID actor, String note);

}
