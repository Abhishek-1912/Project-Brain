package com.projectbrain.requirement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import com.projectbrain.requirement.AiServiceClient.RequirementDetail;
import com.projectbrain.requirement.Backlog.Requirement;
import com.projectbrain.requirement.Backlog.Story;
import com.projectbrain.requirement.BacklogService.Module;
import org.junit.jupiter.api.Test;

class BacklogTest {

	@Test
	void coverageSeparatesFullPartialUncoveredUnclearAndConstraints() {
		var requirements = List.of(requirement("REQ-001", "API", "EXTRACTED"), requirement("REQ-002", "API", "EXTRACTED"),
				requirement("REQ-003", "API", "EXTRACTED"), requirement("REQ-004", "API", "NEEDS_CLARIFICATION"),
				requirement("REQ-005", "CONSTRAINT", "EXTRACTED"));
		var stories = List.of(story("Admin signs in", "DRAFT", true, "REQ-001", "REQ-004"),
				story("Visitor sends a message", "DRAFT", false, "REQ-002"),
				story("Admin uploads an image", "REJECTED", true, "REQ-003"), story("Dark mode", "DRAFT", true));

		var coverage = Backlog.check(requirements, stories);

		assertThat(coverage.requirements()).extracting(Backlog.RequirementCoverage::status)
			.containsExactly("FULL", "PARTIAL", "UNCOVERED", "UNRESOLVED", "CONSTRAINT");
		assertThat(coverage.issues()).extracting(Backlog.Issue::problem)
			.containsExactly("No job role to review it.", "Not linked to any requirement.");
	}

	@Test
	void requirementsAreAskedForByModuleATimeAndDeliveredOnesAreLeftOut() {
		var requirements = IntStream.rangeClosed(1, 15)
			.mapToObj(number -> new Module(number == 15 ? "Blog" : "Auth",
					List.of(new RequirementDetail("REQ-" + number, "t", "d", "LOW"))))
			.toList();

		var batches = StoryBacklogRunner.batches(requirements, Set.of("REQ-1"));

		assertThat(batches).extracting(Module::name).containsExactly("Auth", "Auth", "Blog");
		assertThat(batches.get(0).requirements()).hasSize(StoryBacklogRunner.PER_CALL);
	}

	private static Requirement requirement(String code, String category, String status) {
		return new Requirement(code, code, category, status, false);
	}

	private static Story story(String title, String status, boolean role, String... codes) {
		return new Story(UUID.randomUUID(), title, status, role, List.of(codes), List.of());
	}

}
