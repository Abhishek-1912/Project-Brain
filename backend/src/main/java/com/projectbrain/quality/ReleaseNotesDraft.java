package com.projectbrain.quality;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** The first draft of a release's notes, built from its tasks without any model. */
final class ReleaseNotesDraft {

	static final int MAX = 50_000;

	private static final List<String> WORST_FIRST = List.of("CRITICAL", "HIGH", "MEDIUM", "LOW");

	private ReleaseNotesDraft() {
	}

	static String build(String name, List<Item> done, List<Item> fixedDefects, List<Item> openDefects) {
		StringBuilder notes = new StringBuilder("# ").append(line(name)).append('\n');
		section(notes, "New and changed", done);
		section(notes, "Fixed defects", worstFirst(fixedDefects));
		section(notes, "Known issues", worstFirst(openDefects));
		return notes.length() <= MAX ? notes.toString() : notes.substring(0, MAX);
	}

	private static void section(StringBuilder notes, String heading, List<Item> items) {
		if (items.isEmpty()) {
			return;
		}
		notes.append("\n## ").append(heading).append("\n\n");
		for (Item item : items) {
			notes.append("- ").append(line(item.title()));
			if (item.severity() != null) {
				notes.append(" (").append(item.severity().charAt(0))
					.append(item.severity().substring(1).toLowerCase(Locale.ROOT)).append(')');
			}
			notes.append('\n');
		}
	}

	private static List<Item> worstFirst(List<Item> items) {
		return items.stream().sorted(Comparator.comparingInt(item -> WORST_FIRST.indexOf(item.severity()))).toList();
	}

	/** Titles are typed by people, so a line break must not start a new heading or list. */
	private static String line(String text) {
		return text.replaceAll("\\s+", " ").strip();
	}

	/** severity is null for a plain task. */
	record Item(String title, String severity) {
	}

}
