package com.projectbrain.delivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class TokenCipherTest {

	private static final String KEY = Base64.getEncoder().encodeToString(new byte[32]);

	private final TokenCipher cipher = new TokenCipher(KEY);

	private final UUID org = UUID.randomUUID();

	@Test
	void aTokenRoundTripsAndIsNotStoredInTheClear() {
		TokenCipher.Sealed sealed = cipher.seal(org, "jira-secret-token");

		assertThat(new String(sealed.ciphertext(), StandardCharsets.ISO_8859_1)).doesNotContain("jira-secret-token");
		assertThat(cipher.open(org, sealed)).isEqualTo("jira-secret-token");
	}

	@Test
	void aChangedCiphertextIsRefused() {
		TokenCipher.Sealed sealed = cipher.seal(org, "jira-secret-token");
		sealed.ciphertext()[0] ^= 1;

		assertThatThrownBy(() -> cipher.open(org, sealed)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void anotherOrganizationCannotOpenIt() {
		TokenCipher.Sealed sealed = cipher.seal(org, "jira-secret-token");

		assertThatThrownBy(() -> cipher.open(UUID.randomUUID(), sealed)).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void withoutAKeyItIsNotConfigured() {
		assertThat(new TokenCipher("").configured()).isFalse();
		assertThat(new TokenCipher("too-short").configured()).isFalse();
		assertThat(cipher.configured()).isTrue();
	}

}
