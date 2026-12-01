package com.projectbrain.shared.web;

public class ConflictException extends RuntimeException {

	private final String code;

	public ConflictException(String detail) {
		this(detail, null);
	}

	/** The code lets a screen recognise a conflict it can resolve, such as by asking the person to confirm. */
	public ConflictException(String detail, String code) {
		super(detail);
		this.code = code;
	}

	public String code() {
		return code;
	}

}
