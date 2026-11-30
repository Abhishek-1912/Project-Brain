package com.projectbrain.support;

import java.security.KeyPairGenerator;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;

import com.projectbrain.delivery.FakeGitHub;
import org.springframework.test.context.DynamicPropertyRegistry;

/** One fake GitHub and one throwaway app key shared by the API tests that need GitHub. */
public final class GitHubTestSupport {

	public static final FakeGitHub GITHUB = new FakeGitHub();

	public static final String PRIVATE_KEY = newKey();

	private GitHubTestSupport() {
	}

	public static void register(DynamicPropertyRegistry registry) {
		registry.add("projectbrain.github.api-url", GITHUB::url);
		registry.add("projectbrain.github.app-id", () -> "12345");
		registry.add("projectbrain.github.private-key", () -> PRIVATE_KEY);
		registry.add("projectbrain.github.app-slug", () -> "project-brain-test");
	}

	/** A repository the app can see, with installation 7, id 42 and branch main, plus its token route. */
	public static void privateRepository(String owner, String name, long id) {
		GITHUB.on("POST", "/app/installations/7/access_tokens", 201,
				"{\"token\":\"ghs_test\",\"expires_at\":\"2999-01-01T00:00:00Z\"}");
		GITHUB.on("GET", "/repos/" + owner + "/" + name, 200,
				"{\"id\":" + id + ",\"default_branch\":\"main\",\"private\":true}");
	}

	private static String newKey() {
		try {
			KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
			generator.initialize(2048);
			return "-----BEGIN PRIVATE KEY-----\n"
					+ Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(generator.generateKeyPair().getPrivate().getEncoded())
					+ "\n-----END PRIVATE KEY-----\n";
		}
		catch (NoSuchAlgorithmException ex) {
			throw new ExceptionInInitializerError(ex);
		}
	}

}
