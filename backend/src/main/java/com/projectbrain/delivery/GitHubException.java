package com.projectbrain.delivery;

/** A GitHub call failed. The message never contains a token. */
public class GitHubException extends RuntimeException {

	private final int status;

	private final String code;

	GitHubException(int status, String code) {
		super("GitHub request failed: " + code + " (HTTP " + status + ")");
		this.status = status;
		this.code = code;
	}

	static GitHubException fromStatus(int status) {
		String code = switch (status) {
			case 404 -> "NOT_FOUND";
			case 401, 403 -> "FORBIDDEN";
			case 409, 422 -> "CONFLICT";
			default -> "UNAVAILABLE";
		};
		return new GitHubException(status, code);
	}

	public int status() {
		return status;
	}

	public String code() {
		return code;
	}

}
