package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.projectbrain.requirement.RequirementInventoryService.ItemView;
import com.projectbrain.requirement.SourceCheck.Line;
import tools.jackson.databind.JsonNode;

/**
 * How far each saved requirement's source can be trusted, and the corrections to propose. Everything is worked out
 * from saved data when asked; nothing changes until a person confirms a repair.
 */
final class SourceRepairs {

	/** Share of meaningful title words two requirements from one line need to be taken for the same thing. */
	private static final double REPEATS = 0.3;

	/** Share of a summary's title words a detailed requirement must hold to be offered as what it repeats. */
	private static final double RESTATES = 0.5;

	private static final int MAX_REPLACEMENTS = 3;

	/** Fewer numbered titles than this from one line may well be real names. */
	private static final int PLACEHOLDERS = 3;

	private static final Pattern PLACEHOLDER = Pattern
		.compile("(?i)^(.*\\b(?:type|item|resource|entity|module|feature))\\s*#?\\s*\\d{1,3}$");

	private SourceRepairs() {
	}

	enum State {

		VERIFIED, NOT_IN_LATEST, SOURCE_CHANGED, REMOVED, NEEDS_REVIEW, SUPERSEDED, DISMISSED

	}

	enum Kind {

		USE_LINE, RESTORE_WORDING, CONFIRM_SOURCE, SUPERSEDE, MARK_DUPLICATE, DISMISS_PLACEHOLDER

	}

	/** A proposal about one requirement. The line, earlier wording or replacements say what confirming it does. */
	record Repair(ItemView item, Kind kind, String message, Integer line, JsonNode wording, List<String> supersededBy) {
	}

	static State state(ItemView item, NavigableMap<Integer, Line> lines) {
		if ("DISMISSED".equals(item.status())) {
			return item.supersededBy().isEmpty() ? State.DISMISSED : State.SUPERSEDED;
		}
		if (item.sourceChanged()) {
			return State.SOURCE_CHANGED;
		}
		if (item.notFound() && !lines.isEmpty()) {
			Set<String> present = lines.values().stream().map(line -> line.text().strip()).collect(Collectors.toSet());
			List<String> source = item.sourceText().lines().map(String::strip).filter(line -> !line.isEmpty()).toList();
			long still = source.stream().filter(present::contains).count();
			if (still < source.size()) {
				return still == 0 ? State.REMOVED : State.SOURCE_CHANGED;
			}
		}
		if (item.lineRefs().isEmpty() || !item.sourceConfirmed() && (item.quoteUnverified()
				|| !item.edited() && SourceCheck.headingsOnly(refs(item), lines) || likelierLine(item, lines).isPresent())) {
			return State.NEEDS_REVIEW;
		}
		return item.notFound() ? State.NOT_IN_LATEST : State.VERIFIED;
	}

	/** The statements that at least one trustworthy requirement claims. */
	static Set<Integer> verifiedLines(List<ItemView> items, NavigableMap<Integer, Line> lines) {
		Set<Integer> verified = new HashSet<>();
		for (ItemView item : items) {
			State state = state(item, lines);
			if (state == State.VERIFIED || state == State.NOT_IN_LATEST) {
				refs(item).stream()
					.filter(ref -> lines.containsKey(ref) && lines.get(ref).claimable())
					.forEach(verified::add);
			}
		}
		return verified;
	}

	static List<Repair> propose(List<ItemView> items, NavigableMap<Integer, Line> lines) {
		Map<ItemView, State> states = new LinkedHashMap<>();
		items.forEach(item -> states.put(item, state(item, lines)));
		List<Repair> repairs = new ArrayList<>();
		states.forEach((item, state) -> {
			if (state == State.NEEDS_REVIEW && !item.lineRefs().isEmpty()) {
				repairs.add(wrongSource(item, lines));
			}
		});
		repairs.addAll(repeats(states, lines));
		Set<ItemView> proposed = repairs.stream().map(Repair::item).collect(Collectors.toCollection(HashSet::new));
		List<ItemView> open = states.entrySet()
			.stream()
			.filter(entry -> entry.getValue() == State.VERIFIED || entry.getValue() == State.NOT_IN_LATEST)
			.map(Map.Entry::getKey)
			.filter(item -> !item.sourceConfirmed() && !item.edited() && !proposed.contains(item))
			.toList();
		List<Repair> placeholders = placeholders(open);
		repairs.addAll(placeholders);
		placeholders.forEach(repair -> proposed.add(repair.item()));
		repairs.addAll(restatements(open.stream().filter(item -> !proposed.contains(item)).toList(), states, lines));
		return repairs;
	}

	private static Repair wrongSource(ItemView item, NavigableMap<Integer, Line> lines) {
		String quoted = quoted(item, lines);
		Optional<Integer> likelier = likelierLine(item, lines);
		// An earlier title that fits the quoted line means the title moved, not the source.
		if (likelier.isPresent()) {
			for (int index = item.history().size() - 1; index >= 0; index--) {
				JsonNode before = item.history().get(index).path("before");
				String title = before.path("title").asString("");
				if (!title.equals(item.title()) && SourceCheck.related(title, quoted)) {
					return new Repair(item, Kind.RESTORE_WORDING,
							"%s “%s” was “%s” before, which matches the line it quotes."
								.formatted(item.code(), item.title(), title),
							null, before, List.of());
				}
			}
			Line line = lines.get(likelier.get());
			return new Repair(item, Kind.USE_LINE, "%s “%s” quotes “%s”. Line %d, “%s”, matches it."
				.formatted(item.code(), item.title(), quoted, line.number(), line.text()), line.number(), null, List.of());
		}
		String doubt = SourceCheck.headingsOnly(refs(item), lines) ? "it cites only a heading."
				: "the words the AI quoted were not found where it points.";
		return new Repair(item, Kind.CONFIRM_SOURCE, "%s “%s”: %s".formatted(item.code(), item.title(), doubt), null,
				null, List.of());
	}

	/** A requirement that was not found, and found ones from the same line that say the same thing. */
	private static List<Repair> repeats(Map<ItemView, State> states, NavigableMap<Integer, Line> lines) {
		List<Repair> repairs = new ArrayList<>();
		Set<ItemView> taken = new HashSet<>();
		states.forEach((missing, state) -> {
			if (state != State.NOT_IN_LATEST) {
				return;
			}
			Set<Integer> own = statements(missing, lines);
			List<ItemView> again = states.entrySet()
				.stream()
				.filter(entry -> entry.getValue() == State.VERIFIED && !taken.contains(entry.getKey()))
				.map(Map.Entry::getKey)
				.filter(other -> statements(other, lines).stream().anyMatch(own::contains))
				.filter(other -> similarity(missing.title(), other.title()) >= REPEATS)
				.toList();
			if (again.isEmpty()) {
				return;
			}
			taken.addAll(again);
			if (again.size() > 1) {
				// Split into finer requirements: the broad one is replaced.
				repairs.add(supersede(missing, again));
				return;
			}
			// Said twice: the older number stays.
			ItemView other = again.get(0);
			boolean older = number(missing) < number(other);
			repairs.add(supersede(older ? other : missing, List.of(older ? missing : other)));
		});
		return repairs;
	}

	/** "Content Type 1" to "Content Type 7" from one line: a count was read, and no names. */
	private static List<Repair> placeholders(List<ItemView> items) {
		Map<String, List<ItemView>> groups = new LinkedHashMap<>();
		items.forEach(item -> {
			Matcher numbered = PLACEHOLDER.matcher(item.title().strip());
			if (numbered.matches()) {
				groups.computeIfAbsent(numbered.group(1).toLowerCase(Locale.ROOT) + refs(item), key -> new ArrayList<>())
					.add(item);
			}
		});
		return groups.values()
			.stream()
			.filter(group -> group.size() >= PLACEHOLDERS)
			.flatMap(List::stream)
			.map(item -> new Repair(item, Kind.DISMISS_PLACEHOLDER,
					"%s “%s” is a numbered placeholder: its line gives a count, not names. Check that the named requirements exist."
						.formatted(item.code(), item.title()),
					null, null, List.of()))
			.toList();
	}

	/**
	 * Requirements that come only from a timeline, a list of deliverables or the like, with the detailed requirements
	 * they seem to repeat. One that matches nothing is left alone: it may be the only place something is said.
	 */
	private static List<Repair> restatements(List<ItemView> open, Map<ItemView, State> states,
			NavigableMap<Integer, Line> lines) {
		List<ItemView> detailed = states.entrySet()
			.stream()
			.filter(entry -> entry.getValue() != State.DISMISSED && entry.getValue() != State.SUPERSEDED)
			.map(Map.Entry::getKey)
			.filter(item -> !summaryOnly(item, lines) && !PLACEHOLDER.matcher(item.title().strip()).matches())
			.toList();
		List<Repair> repairs = new ArrayList<>();
		for (ItemView item : open) {
			Set<String> wanted = SourceCheck.words(item.title());
			if (wanted.isEmpty() || !summaryOnly(item, lines)) {
				continue;
			}
			Map<ItemView, Double> shares = new LinkedHashMap<>();
			detailed.forEach(other -> {
				double share = (double) SourceCheck.score(wanted, other.title() + " " + other.sourceText())
						/ wanted.size();
				if (share >= RESTATES) {
					shares.put(other, share);
				}
			});
			if (shares.isEmpty()) {
				continue;
			}
			List<String> by = shares.entrySet()
				.stream()
				.sorted(Comparator.<Map.Entry<ItemView, Double>>comparingDouble(entry -> -entry.getValue())
					.thenComparingDouble(entry -> -similarity(item.title(), entry.getKey().title())))
				.limit(MAX_REPLACEMENTS)
				.map(entry -> entry.getKey().code())
				.toList();
			String section = lines.get(statements(item, lines).iterator().next()).section();
			repairs.add(new Repair(item, Kind.MARK_DUPLICATE,
					"%s “%s” is listed under “%s” and may repeat %s. Keep it if it says anything they don’t.".formatted(
							item.code(), item.title(), section.substring(section.lastIndexOf('>') + 1).strip(),
							String.join(", ", by)),
					null, null, by));
		}
		return repairs;
	}

	private static boolean summaryOnly(ItemView item, NavigableMap<Integer, Line> lines) {
		Set<Integer> own = statements(item, lines);
		return !own.isEmpty() && own.stream().allMatch(ref -> lines.get(ref).summarises());
	}

	private static Repair supersede(ItemView replaced, List<ItemView> by) {
		List<String> codes = by.stream().map(ItemView::code).toList();
		return new Repair(replaced, Kind.SUPERSEDE, "%s “%s” repeats %s from the same line."
			.formatted(replaced.code(), replaced.title(), String.join(" and ", codes)), null, null, codes);
	}

	private static Optional<Integer> likelierLine(ItemView item, NavigableMap<Integer, Line> lines) {
		// A person's own wording need not repeat the document's.
		return item.edited() ? Optional.empty()
				: SourceCheck.likelierLine(item.title(), item.description(), refs(item), lines);
	}

	private static String quoted(ItemView item, NavigableMap<Integer, Line> lines) {
		return statements(item, lines).stream().map(ref -> lines.get(ref).text()).collect(Collectors.joining(" "));
	}

	private static Set<Integer> statements(ItemView item, NavigableMap<Integer, Line> lines) {
		return refs(item).stream()
			.filter(ref -> lines.containsKey(ref) && !lines.get(ref).introduces())
			.collect(Collectors.toCollection(java.util.LinkedHashSet::new));
	}

	static List<Integer> refs(ItemView item) {
		List<Integer> refs = new ArrayList<>();
		item.lineRefs().forEach(ref -> refs.add(ref.asInt()));
		return refs;
	}

	private static double similarity(String first, String second) {
		Set<String> a = SourceCheck.words(first);
		Set<String> b = SourceCheck.words(second);
		Set<String> both = new HashSet<>(a);
		both.retainAll(b);
		Set<String> all = new HashSet<>(a);
		all.addAll(b);
		return all.isEmpty() ? 0 : (double) both.size() / all.size();
	}

	private static int number(ItemView item) {
		return Integer.parseInt(item.code().substring(4));
	}

}
