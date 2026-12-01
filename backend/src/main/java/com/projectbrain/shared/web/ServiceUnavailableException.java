package com.projectbrain.shared.web;

public class ServiceUnavailableException extends RuntimeException {

	private final String code;

	public ServiceUnavailableException(String detail) {
		this(detail, null);
	}

	public ServiceUnavailableException(String detail, String code) {
		super(detail);
		this.code = code;
	}

	public String code() {
		return code;
	}

}
