package com.projectbrain.quality;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.UUID;

import com.projectbrain.quality.ReleaseNotesDraft.Item;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

class ReleaseNotesDraftTest {

	@Test
	void listsNewWorkFixedDefectsAndKnownIssuesWorstFirst() {
		String notes = ReleaseNotesDraft.build("v1", List.of(new Item("Add login", null)),
				List.of(new Item("Typo", "LOW"), new Item("Crash\non pay", "CRITICAL")),
				List.of(new Item("Slow list", "MEDIUM")));

		assertThat(notes).isEqualTo("""
				# v1

				## New and changed

				- Add login

				## Fixed defects

				- Crash on pay (Critical)
				- Typo (Low)

				## Known issues

				- Slow list (Medium)
				""");
	}

	@Test
	void emptySectionsAreLeftOut() {
		assertThat(ReleaseNotesDraft.build("v2", List.of(), List.of(), List.of())).isEqualTo("# v2\n");
		assertThat(ReleaseNotesDraft.build("v2", List.of(new Item("Search", null)), List.of(), List.of()))
			.contains("## New and changed")
			.doesNotContain("Fixed defects")
			.doesNotContain("Known issues");
	}

	@Test
	void longNotesAreCutToTheLimit() {
		List<Item> many = java.util.Collections.nCopies(600, new Item("x".repeat(200), null));
		assertThat(ReleaseNotesDraft.build("big", many, List.of(), List.of()).length()).isLessThanOrEqualTo(50_000);
	}

	@ParameterizedTest
	@CsvSource(delimiter = '|', value = { "v1.2.0|v1.2.0", "Sprint 4: demo!|Sprint-4-demo", "  --release--  |release",
			"a..b|a.b", "build.lock|build", "R_1 / R_2|R_1-R_2" })
	void tagNamesAreCleaned(String name, String tag) {
		assertThat(ReleaseTags.of(name, UUID.randomUUID())).isEqualTo(tag);
	}

	@Test
	void aNameWithNothingUsableGetsAnIdTag() {
		UUID id = UUID.fromString("12345678-1111-2222-3333-444455556666");
		assertThat(ReleaseTags.of("!!!", id)).isEqualTo("release-12345678");
		assertThat(ReleaseTags.of("a".repeat(150), id)).hasSize(100);
	}

}
