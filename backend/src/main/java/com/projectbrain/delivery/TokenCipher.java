package com.projectbrain.delivery;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * AES-256-GCM for tokens Project Brain must keep, such as a Jira API token. The organization id is bound to each
 * value, so a stored token cannot be moved to another organization.
 */
class TokenCipher {

	record Sealed(byte[] ciphertext, byte[] nonce) {
	}

	private static final int NONCE_BYTES = 12;

	private static final int TAG_BITS = 128;

	private final SecureRandom random = new SecureRandom();

	private final SecretKeySpec key;

	TokenCipher(String base64Key) {
		SecretKeySpec parsed = null;
		try {
			byte[] bytes = Base64.getDecoder().decode(base64Key == null ? "" : base64Key.strip());
			if (bytes.length == 32) {
				parsed = new SecretKeySpec(bytes, "AES");
			}
		}
		catch (IllegalArgumentException ex) {
			parsed = null;
		}
		this.key = parsed;
	}

	boolean configured() {
		return key != null;
	}

	Sealed seal(UUID orgId, String plaintext) {
		byte[] nonce = new byte[NONCE_BYTES];
		random.nextBytes(nonce);
		try {
			Cipher cipher = cipher(Cipher.ENCRYPT_MODE, nonce, orgId);
			return new Sealed(cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8)), nonce);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Could not encrypt the token.");
		}
	}

	String open(UUID orgId, Sealed sealed) {
		try {
			Cipher cipher = cipher(Cipher.DECRYPT_MODE, sealed.nonce(), orgId);
			return new String(cipher.doFinal(sealed.ciphertext()), StandardCharsets.UTF_8);
		}
		catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Could not decrypt the token.");
		}
	}

	private Cipher cipher(int mode, byte[] nonce, UUID orgId) throws GeneralSecurityException {
		if (key == null) {
			throw new GeneralSecurityException("No key");
		}
		Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
		cipher.updateAAD(ByteBuffer.allocate(16).putLong(orgId.getMostSignificantBits())
			.putLong(orgId.getLeastSignificantBits())
			.array());
		return cipher;
	}

}
