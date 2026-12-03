package com.projectbrain.requirement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Collections;
import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

class StoryRequestSizeTest {

	@Test
	void shortConstraintsAreSentWhole() {
		List<String> constraints = List.of("Java: use Java 21", "Postgres: one database");

		assertThat(StoryBacklogRunner.shortened(constraints)).isEqualTo(constraints);
	}

	@Test
	void manyLongConstraintsAreCutButNoneIsDropped() {
		List<String> cut = StoryBacklogRunner.shortened(Collections.nCopies(40, "x".repeat(900)));

		assertThat(cut).hasSize(40);
		assertThat(cut.stream().mapToInt(String::length).sum()).isLessThanOrEqualTo(6000);
	}

	@Test
	void onlyTheNewestTitlesThatFitAreSent() {
		List<String> titles = IntStream.range(0, 200).mapToObj(n -> "Story %03d %s".formatted(n, "x".repeat(40))).toList();

		List<String> sent = StoryBacklogRunner.latest(titles);

		assertThat(sent.get(sent.size() - 1)).startsWith("Story 199");
		assertThat(sent.stream().mapToInt(String::length).sum()).isLessThanOrEqualTo(4000);
	}

}
