package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.stream.Collectors;

/**
 * Decides which newly extracted requirement is which stored one, so a requirement keeps its number when it is
 * reworded. Anything doubtful is left unmatched: a wrong match would move a number to a different requirement.
 */
final class InventoryMatcher {

	/** Share of title words two requirements from the same line need to be taken for one. */
	private static final double SAME_TITLE = 0.6;

	private InventoryMatcher() {
	}

	/**
	 * A requirement as far as matching cares: its title and the statements it came from. In an unchanged document a
	 * statement is identified by its line number as well as its words, so repeated text stays apart.
	 */
	record Candidate(String title, Set<String> sourceLines) {
	}

	/** Index of the stored requirement for each found one that has a match. */
	static Map<Integer, Integer> match(List<Candidate> stored, List<Candidate> found) {
		Map<Integer, Integer> matches = new LinkedHashMap<>();
		Set<Integer> used = new HashSet<>();
		for (int next = 0; next < found.size(); next++) {
			for (int old = 0; old < stored.size(); old++) {
				if (!used.contains(old) && key(stored.get(old).title()).equals(key(found.get(next).title()))) {
					matches.put(next, old);
					used.add(old);
					break;
				}
			}
		}
		// The same lines alone prove nothing, since a line number can be wrong: the titles have to agree as well.
		onlyOneEachSide(stored, found, matches, used, (old, next) -> !old.sourceLines().isEmpty()
				&& old.sourceLines().equals(next.sourceLines()) && SourceCheck.related(old.title(), next.title()));
		List<Pair> pairs = new ArrayList<>();
		for (int next = 0; next < found.size(); next++) {
			for (int old = 0; old < stored.size(); old++) {
				if (matches.containsKey(next) || used.contains(old)
						|| stored.get(old).sourceLines().stream().noneMatch(found.get(next).sourceLines()::contains)) {
					continue;
				}
				double similarity = similarity(stored.get(old).title(), found.get(next).title());
				if (similarity >= SAME_TITLE) {
					pairs.add(new Pair(old, next, similarity));
				}
			}
		}
		pairs.sort(Comparator.comparingDouble(Pair::similarity).reversed());
		for (Pair pair : pairs) {
			if (!matches.containsKey(pair.next()) && !used.contains(pair.old())) {
				matches.put(pair.next(), pair.old());
				used.add(pair.old());
			}
		}
		return matches;
	}

	private static void onlyOneEachSide(List<Candidate> stored, List<Candidate> found, Map<Integer, Integer> matches,
			Set<Integer> used, BiPredicate<Candidate, Candidate> same) {
		for (int next = 0; next < found.size(); next++) {
			if (matches.containsKey(next)) {
				continue;
			}
			Candidate candidate = found.get(next);
			List<Integer> olds = new ArrayList<>();
			for (int old = 0; old < stored.size(); old++) {
				if (!used.contains(old) && same.test(stored.get(old), candidate)) {
					olds.add(old);
				}
			}
			if (olds.size() != 1) {
				continue;
			}
			Candidate old = stored.get(olds.get(0));
			int rivals = 0;
			for (int other = 0; other < found.size(); other++) {
				if (!matches.containsKey(other) && same.test(old, found.get(other))) {
					rivals++;
				}
			}
			if (rivals == 1) {
				matches.put(next, olds.get(0));
				used.add(olds.get(0));
			}
		}
	}

	static String key(String title) {
		return title.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
	}

	private static double similarity(String first, String second) {
		Set<String> a = words(first);
		Set<String> b = words(second);
		Set<String> both = new HashSet<>(a);
		both.retainAll(b);
		Set<String> all = new HashSet<>(a);
		all.addAll(b);
		return all.isEmpty() ? 0 : (double) both.size() / all.size();
	}

	private static Set<String> words(String title) {
		return Arrays.stream(key(title).split(" ")).filter(word -> !word.isEmpty()).collect(Collectors.toSet());
	}

	private record Pair(int old, int next, double similarity) {
	}

}
