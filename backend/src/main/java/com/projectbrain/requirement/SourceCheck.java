package com.projectbrain.requirement;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import tools.jackson.databind.JsonNode;

/**
 * Checks that a requirement cites the document lines it came from. A model returns a wrong line number now and then,
 * so a number alone is never trusted. No model is involved.
 */
final class SourceCheck {

	/** How far from a cited line the right one is looked for. */
	private static final int NEARBY = 2;

	/** Quotes shorter than this match too many lines to be looked for beyond the cited ones. */
	private static final int MIN_PARTIAL_QUOTE = 8;

	private static final int MIN_FRAGMENT = 3;

	private static final Pattern DASHES = Pattern.compile("[\\u2010-\\u2015\\u2212]");

	private static final Pattern CHECKBOX = Pattern.compile("[\\u2610-\\u2612\\u2713\\u2714]");

	/** Headings under which a document repeats what it has already said. */
	private static final Pattern SUMMARY = Pattern.compile(
			"(?i)\\b(timeline|schedule|milestones?|deliverables?|changelog|changes? (from|log|history)|summary|recap)\\b");

	private static final Pattern MARKER = Pattern
		.compile("^\\s*(?:\\d+\\|\\s*)?(?:#{1,6}\\s+|[-*+•●▪◦○]\\s+|\\d{1,3}[.)]\\s+)?");

	/** Words that say how a requirement is phrased and nothing about which line it is. */
	private static final Set<String> COMMON = Set.of("a", "an", "the", "and", "or", "of", "for", "to", "in", "on", "with",
			"from", "by", "as", "is", "be", "use", "using", "all", "each", "new", "up", "page", "screen", "section",
			"implement", "create", "build", "setup", "set", "add", "provide", "define", "configure", "make", "support",
			"handle");

	private SourceCheck() {
	}

	record Line(int number, String text, String kind, boolean claimable, String section) {

		Line(int number, String text, String kind, boolean claimable) {
			this(number, text, kind, claimable, "");
		}

		boolean heading() {
			return "HEADING".equals(kind);
		}

		/** Whether the line sits under a heading such as a timeline or a list of deliverables. */
		boolean summarises() {
			String[] path = section.split(" > ");
			// The first heading names the whole document.
			for (int index = path.length > 1 ? 1 : 0; index < path.length; index++) {
				if (SUMMARY.matcher(path[index]).find()) {
					return true;
				}
			}
			return false;
		}

		/** A heading or a list introduction names a group; it is rarely the statement itself. */
		boolean introduces() {
			return "LEAD_IN".equals(kind) || "HEADING".equals(kind);
		}

	}

	static NavigableMap<Integer, Line> lines(Iterable<JsonNode> checklist) {
		NavigableMap<Integer, Line> lines = new TreeMap<>();
		checklist.forEach(node -> lines.put(node.get("number").asInt(), new Line(node.get("number").asInt(),
				node.get("text").asString(), node.path("kind").asString(""), node.path("claimable").asBoolean(false),
				node.path("section").asString(""))));
		return lines;
	}

	/**
	 * The nearby line a requirement more likely came from, when the lines it cites share no word with its title, that
	 * line does, and it also explains the description better. Empty when there is nothing to doubt.
	 */
	static Optional<Integer> likelierLine(String title, String description, Collection<Integer> refs,
			NavigableMap<Integer, Line> lines) {
		Set<String> wanted = words(title);
		List<Line> cited = statements(refs, lines);
		if (wanted.isEmpty() || cited.isEmpty()
				|| !headingsOnly(refs, lines) && cited.stream().anyMatch(line -> score(wanted, line.text()) > 0)) {
			return Optional.empty();
		}
		Set<String> meant = words(title + " " + description);
		int explained = headingsOnly(refs, lines) ? -1
				: score(meant, cited.stream().map(Line::text).collect(Collectors.joining(" ")));
		return cited.stream()
			.flatMap(line -> lines.subMap(line.number() - NEARBY, true, line.number() + NEARBY, true).values().stream())
			.filter(line -> line.claimable() && !refs.contains(line.number()) && !tableHeader(line.number(), lines))
			.filter(line -> score(wanted, line.text()) > 0 && score(meant, line.text()) > explained)
			.min(Comparator.<Line>comparingInt(line -> -score(wanted, line.text()))
				.thenComparingInt(line -> distance(line.number(), cited))
				.thenComparingInt(Line::number))
			.map(Line::number);
	}

	/** A requirement that cites only headings names a topic, not the statement it came from. */
	static boolean headingsOnly(Collection<Integer> refs, NavigableMap<Integer, Line> lines) {
		List<Line> cited = statements(refs, lines);
		return !cited.isEmpty() && cited.stream().allMatch(Line::heading);
	}

	/** The first row of a table, when every cell is a short column name. */
	static boolean tableHeader(int number, NavigableMap<Integer, Line> lines) {
		if (!row(lines.get(number)) || row(lines.get(number - 1)) || !row(lines.get(number + 1))) {
			return false;
		}
		return Arrays.stream(lines.get(number).text().split("\\|"))
			.map(cell -> cell.replaceAll("\\([^)]*\\)", "").strip())
			.filter(cell -> !cell.isEmpty())
			.allMatch(cell -> cell.matches("\\p{L}+( \\p{L}+)?"));
	}

	private static boolean row(Line line) {
		return line != null && line.text().strip().startsWith("|");
	}

	/**
	 * The lines a requirement really cites, judged by the words it quoted. The cited numbers stand when one of them
	 * holds the quote; otherwise the line that does replaces the wrong ones. Empty when no line holds the quote.
	 */
	static Optional<TreeSet<Integer>> citedBy(String quote, Collection<Integer> refs, NavigableMap<Integer, Line> lines) {
		String wanted = plain(quote);
		if (wanted.isEmpty()) {
			return Optional.empty();
		}
		List<Line> holding = lines.values().stream().filter(line -> plain(line.text()).equals(wanted)).toList();
		if (holding.isEmpty() && wanted.length() >= MIN_PARTIAL_QUOTE) {
			holding = lines.values().stream().filter(line -> plain(line.text()).contains(wanted)).toList();
		}
		if (holding.isEmpty()) {
			// A short fragment, or a quote that runs over several lines, is looked for only where it was cited.
			return quotedFrom(wanted, refs, lines) ? Optional.of(new TreeSet<>(refs)) : Optional.empty();
		}
		if (holding.stream().anyMatch(line -> refs.contains(line.number()))) {
			return Optional.of(new TreeSet<>(refs));
		}
		List<Line> cited = statements(refs, lines);
		Line found = holding.stream()
			.min(Comparator.comparingInt(line -> distance(line.number(), cited)))
			.orElseThrow();
		return Optional.of(withLine(found.number(), refs, lines));
	}

	private static boolean quotedFrom(String wanted, Collection<Integer> refs, NavigableMap<Integer, Line> lines) {
		if (wanted.length() < MIN_FRAGMENT) {
			return false;
		}
		String together = new TreeSet<>(refs).stream()
			.filter(lines::containsKey)
			.map(ref -> plain(lines.get(ref).text()))
			.collect(Collectors.joining(" "));
		return Pattern.compile("(?<![\\p{L}\\p{N}])" + Pattern.quote(wanted) + "(?![\\p{L}\\p{N}])")
			.matcher(together)
			.find();
	}

	/** The given line, keeping the cited headings and introductions above it. */
	static TreeSet<Integer> withLine(int number, Collection<Integer> refs, NavigableMap<Integer, Line> lines) {
		TreeSet<Integer> result = new TreeSet<>();
		result.add(number);
		refs.stream()
			.filter(ref -> ref < number && lines.containsKey(ref) && lines.get(ref).introduces())
			.forEach(result::add);
		return result;
	}

	/** Whether two texts share a word that says something. */
	static boolean related(String first, String second) {
		return score(words(first), second) > 0;
	}

	static Set<String> words(String text) {
		return Arrays.stream(text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+"))
			.map(SourceCheck::singular)
			.filter(word -> word.length() > 1 && !COMMON.contains(word))
			.collect(Collectors.toCollection(LinkedHashSet::new));
	}

	private static String singular(String word) {
		return word.length() > 3 && word.endsWith("s") && !word.endsWith("ss") ? word.substring(0, word.length() - 1)
				: word;
	}

	static int score(Set<String> wanted, String text) {
		Set<String> present = words(text);
		return (int) wanted.stream().filter(word -> present.stream().anyMatch(other -> same(word, other))).count();
	}

	/** "repo" and "repository" are one word. */
	private static boolean same(String first, String second) {
		return first.equals(second) || Math.min(first.length(), second.length()) >= 4
				&& (first.startsWith(second) || second.startsWith(first));
	}

	private static List<Line> statements(Collection<Integer> refs, NavigableMap<Integer, Line> lines) {
		List<Line> cited = new ArrayList<>();
		refs.forEach(ref -> {
			if (lines.containsKey(ref)) {
				cited.add(lines.get(ref));
			}
		});
		List<Line> statements = cited.stream().filter(line -> !line.introduces()).toList();
		return statements.isEmpty() ? cited : statements;
	}

	private static int distance(int number, List<Line> cited) {
		return cited.stream().mapToInt(line -> Math.abs(line.number() - number)).min().orElse(number);
	}

	/** The words as written, without list markers, checkboxes and differences in dashes, quotes and spacing. */
	private static String plain(String text) {
		String same = Normalizer.normalize(text, Normalizer.Form.NFKC)
			.replace('\u2018', '\'')
			.replace('\u2019', '\'')
			.replace('\u201C', '"')
			.replace('\u201D', '"');
		same = DASHES.matcher(same).replaceAll("-");
		same = CHECKBOX.matcher(MARKER.matcher(same).replaceFirst("")).replaceAll("");
		return same.toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").strip();
	}

}
