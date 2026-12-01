package com.projectbrain.quality;

import java.util.UUID;

/** The git tag for a release name, kept to what git accepts. */
final class ReleaseTags {

	private static final int MAX = 100;

	private ReleaseTags() {
	}

	static String of(String name, UUID releaseId) {
		String tag = name.replaceAll("[^A-Za-z0-9._-]", "-").replaceAll("-{2,}", "-").replaceAll("\\.{2,}", ".");
		tag = trim(tag.length() <= MAX ? tag : tag.substring(0, MAX));
		// Git refuses a ref ending in .lock.
		while (tag.endsWith(".lock")) {
			tag = trim(tag.substring(0, tag.length() - ".lock".length()));
		}
		return tag.isEmpty() ? "release-" + releaseId.toString().substring(0, 8) : tag;
	}

	private static String trim(String tag) {
		return tag.replaceAll("^[-.]+|[-.]+$", "");
	}

}
