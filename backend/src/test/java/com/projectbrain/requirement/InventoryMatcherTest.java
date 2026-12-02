package com.projectbrain.requirement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;

import com.projectbrain.requirement.InventoryMatcher.Candidate;
import org.junit.jupiter.api.Test;

class InventoryMatcherTest {

	@Test
	void theSameTitleMatchesEvenWhenTheLinesChanged() {
		assertThat(InventoryMatcher.match(List.of(of("Admin login", "- login")), List.of(of("Admin  LOGIN!", "- sign in"))))
			.isEqualTo(Map.of(0, 0));
	}

	@Test
	void aRewordedRequirementIsRecognisedByItsOwnLines() {
		assertThat(InventoryMatcher.match(List.of(of("Admin login", "- POST /auth/login")),
				List.of(of("Authenticate administrators", "- POST /auth/login"))))
			.isEqualTo(Map.of(0, 0));
	}

	@Test
	void aNumberNeverMovesToAnUnrelatedTitleJustBecauseTheLinesMatch() {
		assertThat(InventoryMatcher.match(List.of(of("Create basic folder structure", "97:- Create basic folder structure")),
				List.of(of("Connect database", "97:- Create basic folder structure"))))
			.isEmpty();
	}

	@Test
	void requirementsSharingOneLineAreNotSwapped() {
		List<Candidate> stored = List.of(of("Manage blog content", "- Content: blog, project"));
		List<Candidate> found = List.of(of("Manage project content", "- Content: blog, project"),
				of("Manage gallery content", "- Content: blog, project"));

		assertThat(InventoryMatcher.match(stored, found)).isEmpty();
	}

	@Test
	void aCloseTitleOnASharedLineMatchesTheBestOne() {
		List<Candidate> stored = List.of(of("Contact form", "- Contact form", "- Contact"));
		List<Candidate> found = List.of(of("Contact form email", "- Contact form"), of("Contact map", "- Contact"));

		assertThat(InventoryMatcher.match(stored, found)).isEqualTo(Map.of(0, 0));
	}

	private static Candidate of(String title, String... lines) {
		return new Candidate(title, Set.of(lines));
	}

}
