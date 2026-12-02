package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Compares two versions of a document line by line. Moving a line or restyling its bullet is not a change. */
final class DocumentChanges {

	private static final int MAX_LINES = 200;

	private static final int SHARED_WORDS = 2;

	private static final Set<String> FILLER = Set.of("this", "that", "with", "what", "which", "should", "will",
			"would", "does", "have", "from", "into", "their", "there", "when", "where", "used", "project", "system",
			"application", "document", "need", "needs", "needed");

	private DocumentChanges() {
	}

	record Lines(List<String> added, List<String> removed) {
	}

	static Lines between(String before, String after) {
		Map<String, String> old = lines(before);
		Map<String, String> next = lines(after);
		return new Lines(missingFrom(old, next), missingFrom(next, old));
	}

	/** True when any line of this source text is one of the removed lines. */
	static boolean touches(String sourceText, List<String> removed) {
		Set<String> gone = lines(String.join("\n", removed)).keySet();
		return lines(sourceText).keySet().stream().anyMatch(gone::contains);
	}

	/** True when the question is about words found in the changed lines. */
	static boolean concerns(String question, Lines changes) {
		Set<String> words = words(question);
		words.retainAll(words(String.join(" ", changes.added()) + " " + String.join(" ", changes.removed())));
		return words.size() >= SHARED_WORDS;
	}

	private static List<String> missingFrom(Map<String, String> other, Map<String, String> these) {
		List<String> missing = new ArrayList<>();
		these.forEach((key, line) -> {
			if (!other.containsKey(key) && missing.size() < MAX_LINES) {
				missing.add(line);
			}
		});
		return missing;
	}

	private static Map<String, String> lines(String text) {
		Map<String, String> result = new LinkedHashMap<>();
		for (String line : text.split("\\R")) {
			String key = line.strip()
				.replaceFirst("^(?:[-*+#>|]+|\\d+[.)])\\s*", "")
				.replaceAll("\\s+", " ")
				.toLowerCase(Locale.ROOT);
			if (!key.isEmpty()) {
				result.putIfAbsent(key, line.strip());
			}
		}
		return result;
	}

	private static Set<String> words(String value) {
		Set<String> words = new HashSet<>(Arrays.asList(value.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")));
		words.removeIf(word -> word.length() < 4 || FILLER.contains(word));
		return words;
	}

}
