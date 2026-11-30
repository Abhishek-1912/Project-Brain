package com.projectbrain.delivery;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PrivateKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Signs GitHub App requests and hands out installation tokens limited to one repository. */
@Component
class GitHubAppTokens {

	/** A cached token is replaced this long before GitHub expires it. */
	private static final Duration REFRESH_MARGIN = Duration.ofMinutes(5);

	record InstallationToken(String token, Instant expiresAt) {

		@Override
		public String toString() {
			return "InstallationToken[expiresAt=" + expiresAt + "]";
		}

	}

	private record Key(long installationId, long repoId, Map<String, String> permissions) {
	}

	private final HttpClient http = HttpClient.newBuilder()
		.version(HttpClient.Version.HTTP_1_1)
		.connectTimeout(Duration.ofSeconds(5))
		.build();

	private final GitHubProperties properties;

	private final JsonMapper json;

	private final Clock clock;

	private final Map<Key, InstallationToken> cache = new ConcurrentHashMap<>();

	private volatile PrivateKey signingKey;

	@Autowired
	GitHubAppTokens(GitHubProperties properties, JsonMapper json) {
		this(properties, json, Clock.systemUTC());
	}

	GitHubAppTokens(GitHubProperties properties, JsonMapper json, Clock clock) {
		this.properties = properties;
		this.json = json;
		this.clock = clock;
	}

	InstallationToken installationToken(long installationId, long repoId, Map<String, String> permissions) {
		Key key = new Key(installationId, repoId, new TreeMap<>(permissions));
		InstallationToken cached = cache.get(key);
		if (cached != null && clock.instant().isBefore(cached.expiresAt().minus(REFRESH_MARGIN))) {
			return cached;
		}
		InstallationToken fresh = request(key);
		cache.put(key, fresh);
		return fresh;
	}

	/** A new token that is never cached or shared, such as the one a worker holds for its run. */
	InstallationToken freshInstallationToken(long installationId, long repoId, Map<String, String> permissions) {
		return request(new Key(installationId, repoId, new TreeMap<>(permissions)));
	}

	/**
	 * A token limited to one repository named in the installation, used only while linking, before its id is known.
	 * Not cached.
	 */
	InstallationToken installationTokenForName(long installationId, String repoName, Map<String, String> permissions) {
		ObjectNode body = json.createObjectNode();
		body.putArray("repositories").add(repoName);
		permissions.forEach(body.putObject("permissions")::put);
		return send(installationId, body);
	}

	private InstallationToken request(Key key) {
		ObjectNode body = json.createObjectNode();
		body.putArray("repository_ids").add(key.repoId());
		ObjectNode permissions = body.putObject("permissions");
		key.permissions().forEach(permissions::put);
		return send(key.installationId(), body);
	}

	private InstallationToken send(long installationId, ObjectNode body) {
		HttpRequest request = HttpRequest
			.newBuilder(URI.create(properties.apiUrl() + "/app/installations/" + installationId + "/access_tokens"))
			.timeout(Duration.ofSeconds(20))
			.header("Authorization", "Bearer " + appJwt())
			.header("Accept", "application/vnd.github+json")
			.header("X-GitHub-Api-Version", HttpGitHubClient.API_VERSION)
			.POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)))
			.build();
		HttpResponse<String> response;
		try {
			response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		}
		catch (java.io.IOException ex) {
			throw new GitHubException(0, "UNAVAILABLE");
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new GitHubException(0, "UNAVAILABLE");
		}
		if (response.statusCode() / 100 != 2) {
			throw GitHubException.fromStatus(response.statusCode());
		}
		JsonNode reply = json.readTree(response.body());
		return new InstallationToken(reply.get("token").asString(), Instant.parse(reply.get("expires_at").asString()));
	}

	private String appJwt() {
		if (!properties.configured()) {
			throw new GitHubException(0, "NOT_CONFIGURED");
		}
		Instant now = clock.instant();
		JWTClaimsSet claims = new JWTClaimsSet.Builder().issuer(properties.appId())
			.issueTime(Date.from(now.minusSeconds(60)))
			.expirationTime(Date.from(now.plusSeconds(540)))
			.build();
		SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
		try {
			jwt.sign(new RSASSASigner(key()));
		}
		catch (JOSEException ex) {
			throw new GitHubException(0, "NOT_CONFIGURED");
		}
		return jwt.serialize();
	}

	private PrivateKey key() {
		PrivateKey current = signingKey;
		if (current == null) {
			current = parse(properties.privateKey());
			signingKey = current;
		}
		return current;
	}

	/** Accepts a PKCS#8 PEM, which is what `openssl pkcs8 -topk8` produces from GitHub's downloaded key. */
	private static PrivateKey parse(String pem) {
		String base64 = pem.replace("\\n", "\n")
			.replaceAll("-----(BEGIN|END) PRIVATE KEY-----", "")
			.replaceAll("\\s", "");
		try {
			return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(Base64.getDecoder().decode(base64)));
		}
		catch (Exception ex) {
			throw new GitHubException(0, "NOT_CONFIGURED");
		}
	}

}
