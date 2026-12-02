package com.projectbrain.requirement;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

import com.projectbrain.requirement.SourceCheck.Line;
import org.junit.jupiter.api.Test;

class SourceCheckTest {

	/** A made-up plan with the shapes that went wrong: shifted numbers, a list under an introduction, repeated text. */
	private static final NavigableMap<Integer, Line> LINES = lines(
			heading(1, "### Day 1 — Server setup"),
			text(2, "- Initialize Server Repo"),
			text(3, "- Setup Quarkus project"),
			text(4, "- Connect database (Postgres)"),
			text(5, "- Create basic folder structure"),
			leadIn(6, "- Add pages for managing:"),
			text(7, "  - About"),
			text(8, "  - Skills"),
			text(9, "  - Projects"),
			text(10, "- Testimonials"),
			heading(11, "### Later"),
			text(12, "- Testimonials"),
			text(13, "- Newsletter"));

	@Test
	void aShiftedNumberIsDoubtedAndTheRightLineSuggested() {
		assertThat(SourceCheck.likelierLine("Initialize server repository", List.of(3), LINES)).contains(2);
		assertThat(SourceCheck.likelierLine("Setup Quarkus project", List.of(4), LINES)).contains(3);
		assertThat(SourceCheck.likelierLine("Connect database", List.of(5), LINES)).contains(4);
		assertThat(SourceCheck.likelierLine("CRUD for About Page", List.of(6, 8), LINES)).contains(7);
		assertThat(SourceCheck.likelierLine("CRUD for Skills Page", List.of(6, 9), LINES)).contains(8);
	}

	@Test
	void aRightNumberIsNotDoubted() {
		assertThat(SourceCheck.likelierLine("CRUD for Projects Page", List.of(6, 9), LINES)).isEmpty();
		assertThat(SourceCheck.likelierLine("Create folder layout", List.of(5), LINES)).isEmpty();
		// Nothing nearby explains it better, so there is nothing to suggest.
		assertThat(SourceCheck.likelierLine("Send newsletters", List.of(5), LINES)).isEmpty();
	}

	@Test
	void theQuoteWinsOverAWrongNumber() {
		assertThat(SourceCheck.citedBy("- Initialize Server Repo", List.of(3), LINES)).hasValueSatisfying(
				refs -> assertThat(refs).containsExactly(2));
		assertThat(SourceCheck.citedBy("About", List.of(6, 8), LINES))
			.hasValueSatisfying(refs -> assertThat(refs).containsExactly(6, 7));
		assertThat(SourceCheck.citedBy("setup quarkus", List.of(3, 4), LINES))
			.hasValueSatisfying(refs -> assertThat(refs).containsExactly(3, 4));
	}

	@Test
	void repeatedTextGoesToTheCopyNearestTheCitedNumber() {
		assertThat(SourceCheck.citedBy("Testimonials", List.of(13), LINES))
			.hasValueSatisfying(refs -> assertThat(refs).containsExactly(12));
		assertThat(SourceCheck.citedBy("Testimonials", List.of(10), LINES))
			.hasValueSatisfying(refs -> assertThat(refs).containsExactly(10));
	}

	@Test
	void aQuoteNoLineHoldsIsNotAccepted() {
		assertThat(SourceCheck.citedBy("Deploy to the moon", List.of(2), LINES)).isEmpty();
		assertThat(SourceCheck.citedBy("  ", List.of(2), LINES)).isEmpty();
	}

	private static NavigableMap<Integer, Line> lines(Line... all) {
		NavigableMap<Integer, Line> lines = new TreeMap<>();
		for (Line line : all) {
			lines.put(line.number(), line);
		}
		return lines;
	}

	private static Line text(int number, String text) {
		return new Line(number, text, "TEXT", true);
	}

	private static Line leadIn(int number, String text) {
		return new Line(number, text, "LEAD_IN", false);
	}

	private static Line heading(int number, String text) {
		return new Line(number, text, "HEADING", false);
	}

}
