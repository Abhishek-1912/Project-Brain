package com.projectbrain.delivery;

import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** The files a QA run may change: tests only. The worker applies the same rule in pb_worker/workspace.py. */
final class QaPaths {

	private static final Set<String> TEST_FOLDERS = Set.of("test", "tests", "__tests__");

	private static final Pattern TEST_FILE = Pattern
		.compile("(.+\\.test\\.[^/]+|.+\\.spec\\.[^/]+|.+Test\\.java|.+Tests\\.java|.+IT\\.java)");

	private QaPaths() {
	}

	static boolean isTestPath(String path) {
		if (path == null || path.isBlank() || path.startsWith("/") || path.contains("\\")) {
			return false;
		}
		List<String> parts = List.of(path.split("/"));
		if (parts.stream().anyMatch(part -> part.isEmpty() || part.equals("..") || part.equals("."))) {
			return false;
		}
		String first = parts.get(0);
		if (first.equals(".git") || (first.equals(".github") && parts.size() > 1 && parts.get(1).equals("workflows"))) {
			return false;
		}
		String file = parts.get(parts.size() - 1);
		return underTestFolder(parts.subList(0, parts.size() - 1)) || TEST_FILE.matcher(file).matches();
	}

	/** A folder named like tests below src/main is product code, such as a package called test. */
	private static boolean underTestFolder(List<String> folders) {
		for (int i = 0; i < folders.size(); i++) {
			if (folders.get(i).equals("src") && i + 1 < folders.size() && folders.get(i + 1).equals("main")) {
				return false;
			}
			if (TEST_FOLDERS.contains(folders.get(i))) {
				return true;
			}
		}
		return false;
	}

}
