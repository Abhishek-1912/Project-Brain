package com.projectbrain.requirement;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class Dependencies {

	private Dependencies() {
	}

	/** True when making {@code story} wait for {@code prerequisite} would close a circle. */
	static boolean createsCycle(Map<UUID, Set<UUID>> waitsFor, UUID story, UUID prerequisite) {
		Deque<UUID> next = new ArrayDeque<>();
		Set<UUID> seen = new HashSet<>();
		next.add(prerequisite);
		while (!next.isEmpty()) {
			UUID current = next.pop();
			if (current.equals(story)) {
				return true;
			}
			if (seen.add(current)) {
				next.addAll(waitsFor.getOrDefault(current, Set.of()));
			}
		}
		return false;
	}

}
