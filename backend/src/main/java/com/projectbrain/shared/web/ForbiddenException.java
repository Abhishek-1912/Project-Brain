package com.projectbrain.shared.web;

public class ForbiddenException extends RuntimeException {

	private final String code;

	public ForbiddenException(String detail) {
		this(detail, null);
	}

	/** The code lets a screen recognise a refusal it can explain, such as a read-only organization. */
	public ForbiddenException(String detail, String code) {
		super(detail);
		this.code = code;
	}

	public String code() {
		return code;
	}

}
