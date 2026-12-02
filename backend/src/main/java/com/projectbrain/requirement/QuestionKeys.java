package com.projectbrain.requirement;

import java.util.Arrays;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Decides whether a question the model returned is one the document already has, so it is never asked twice. */
final class QuestionKeys {

	private static final double SAME = 0.6;

	private static final Set<String> FILLER = Set.of("a", "an", "the", "is", "are", "be", "should", "will", "would",
			"do", "does", "what", "which", "how", "for", "of", "to", "in", "on", "and", "or", "used", "use", "there",
			"any", "this", "that", "it", "with", "project", "system", "application");

	private QuestionKeys() {
	}

	/** Matches brain.question_key in the database. */
	static String key(String question) {
		String value = question.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
		return value.isEmpty() ? question.toLowerCase(Locale.ROOT) : value;
	}

	static boolean alreadyAsked(String key, Collection<String> existing) {
		return similar(key, existing, SAME);
	}

	/** True when one of the existing keys is the same, or shares at least this part of its meaningful words. */
	static boolean similar(String key, Collection<String> existing, double threshold) {
		Set<String> words = words(key);
		return existing.stream().anyMatch(other -> other.equals(key) || overlap(words, words(other)) >= threshold);
	}

	private static Set<String> words(String key) {
		Set<String> words = new HashSet<>(Arrays.asList(key.split(" ")));
		words.removeAll(FILLER);
		return words;
	}

	private static double overlap(Set<String> first, Set<String> second) {
		if (first.isEmpty() || second.isEmpty()) {
			return 0;
		}
		Set<String> shared = new HashSet<>(first);
		shared.retainAll(second);
		return (double) shared.size() / (first.size() + second.size() - shared.size());
	}

}
