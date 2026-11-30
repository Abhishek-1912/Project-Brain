package com.projectbrain.delivery;

/** A Jira call failed. code is UNAUTHORIZED, NOT_FOUND or UNAVAILABLE; the message never holds the token. */
class JiraException extends RuntimeException {

	private final String code;

	JiraException(String code) {
		super("Jira request failed: " + code);
		this.code = code;
	}

	String code() {
		return code;
	}

}
