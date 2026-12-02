package com.projectbrain.shared.web;

import java.util.Map;

public class ConflictException extends RuntimeException {

	private final String code;

	private final Map<String, Object> properties;

	public ConflictException(String detail) {
		this(detail, null);
	}

	/** The code lets a screen recognise a conflict it can resolve, such as by asking the person to confirm. */
	public ConflictException(String detail, String code) {
		this(detail, code, Map.of());
	}

	/** Extra fields returned beside the code, for example which limit was reached and how much is used. */
	public ConflictException(String detail, String code, Map<String, Object> properties) {
		super(detail);
		this.code = code;
		this.properties = properties;
	}

	public String code() {
		return code;
	}

	public Map<String, Object> properties() {
		return properties;
	}

}
