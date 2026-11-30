package com.projectbrain.delivery;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** GitHub App settings. The id and private key come only from the environment. */
@ConfigurationProperties("projectbrain.github")
record GitHubProperties(String apiUrl, String appId, String privateKey, String appSlug, Duration watchInterval) {

	GitHubProperties {
		apiUrl = apiUrl == null || apiUrl.isBlank() ? "https://api.github.com" : apiUrl.replaceAll("/+$", "");
		watchInterval = watchInterval == null ? Duration.ofSeconds(120) : watchInterval;
	}

	boolean configured() {
		return appId != null && !appId.isBlank() && privateKey != null && !privateKey.isBlank();
	}

	@Override
	public String toString() {
		return "GitHubProperties[apiUrl=" + apiUrl + ", appId=" + appId + ", appSlug=" + appSlug + "]";
	}

}
