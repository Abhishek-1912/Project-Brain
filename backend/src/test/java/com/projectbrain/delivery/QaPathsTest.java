package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class QaPathsTest {

	@ParameterizedTest
	@ValueSource(strings = { "src/test/java/a/BTest.java", "web/src/x.test.ts", "web/src/x.spec.tsx", "tests/test_a.py",
			"app/__tests__/a.js", "src/main/java/a/LoginTests.java", "src/it/java/a/LoginIT.java" })
	void testFilesAreAllowed(String path) {
		assertThat(QaPaths.isTestPath(path)).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = { "src/main/App.java", "src/test/../main/App.java", "src/main/AppTest.java/../App.java",
			"pom.xml", ".github/workflows/ci.yml", ".git/config", "/etc/passwd", "test/../../x.txt", "",
			"src/main/Testing.java",
			"src/main/java/com/acme/test/Util.java", "app/src/main/resources/tests/prod.yml" })
	void everythingElseIsRefused(String path) {
		assertThat(QaPaths.isTestPath(path)).isFalse();
	}

}
