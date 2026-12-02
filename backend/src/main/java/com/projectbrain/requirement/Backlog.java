package com.projectbrain.requirement;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Checks stories against the requirement inventory. Plain code, so the answer is the same every time and stays right
 * after a person edits a story or a requirement. It can only vouch for requirements that were extracted.
 */
final class Backlog {

	private Backlog() {
	}

	record Requirement(String code, String title, String category, String status, boolean sourceChanged) {
	}

	record Story(UUID id, String title, String status, boolean hasJobRole, List<String> codes, List<String> findings) {
	}

	record RequirementCoverage(String code, String title, String status, List<UUID> storyIds) {
	}

	record Issue(UUID storyId, String title, String problem) {
	}

	record Coverage(int total, int full, int partial, int uncovered, int unresolved, int constraints,
			List<RequirementCoverage> requirements, List<Issue> issues) {
	}

	static Coverage check(List<Requirement> requirements, List<Story> stories) {
		Map<String, Requirement> known = new LinkedHashMap<>();
		requirements.forEach(requirement -> known.put(requirement.code(), requirement));
		List<Story> live = stories.stream().filter(story -> !"REJECTED".equals(story.status())).toList();
		List<Issue> issues = new ArrayList<>();
		Map<UUID, Boolean> sound = new LinkedHashMap<>();
		List<String> titles = new ArrayList<>();
		for (Story story : live) {
			boolean ok = true;
			if (!known.isEmpty() && story.codes().isEmpty()) {
				issues.add(new Issue(story.id(), story.title(), "Not linked to any requirement."));
				ok = false;
			}
			for (String code : story.codes()) {
				Requirement requirement = known.get(code);
				if (requirement == null) {
					issues.add(new Issue(story.id(), story.title(), code + " is no longer in the inventory."));
				}
				else if (requirement.sourceChanged()) {
					issues.add(new Issue(story.id(), story.title(), code + " changed in the document."));
					ok = false;
				}
			}
			if (!story.hasJobRole()) {
				issues.add(new Issue(story.id(), story.title(), "No job role to review it."));
				ok = false;
			}
			for (String finding : story.findings()) {
				issues.add(new Issue(story.id(), story.title(), "AI check: " + finding));
				ok = false;
			}
			String key = QuestionKeys.key(story.title());
			if (QuestionKeys.similar(key, titles, 0.8)) {
				issues.add(new Issue(story.id(), story.title(), "Looks like a duplicate of another story."));
				ok = false;
			}
			titles.add(key);
			sound.put(story.id(), ok);
		}
		List<RequirementCoverage> result = new ArrayList<>();
		for (Requirement requirement : known.values()) {
			List<UUID> serving = live.stream()
				.filter(story -> story.codes().contains(requirement.code()))
				.map(Story::id)
				.toList();
			String status;
			if ("NEEDS_CLARIFICATION".equals(requirement.status())) {
				status = "UNRESOLVED";
			}
			else if (!serving.isEmpty()) {
				status = serving.stream().anyMatch(sound::get) ? "FULL" : "PARTIAL";
			}
			else {
				status = "CONSTRAINT".equals(requirement.category()) ? "CONSTRAINT" : "UNCOVERED";
			}
			result.add(new RequirementCoverage(requirement.code(), requirement.title(), status, serving));
		}
		return new Coverage(result.size(), count(result, "FULL"), count(result, "PARTIAL"), count(result, "UNCOVERED"),
				count(result, "UNRESOLVED"), count(result, "CONSTRAINT"), result, issues);
	}

	private static int count(List<RequirementCoverage> items, String status) {
		return (int) items.stream().filter(item -> status.equals(item.status())).count();
	}

}
