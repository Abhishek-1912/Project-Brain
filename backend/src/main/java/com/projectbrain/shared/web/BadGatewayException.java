package com.projectbrain.shared.web;

/** A service Project Brain depends on gave no usable answer. */
public class BadGatewayException extends RuntimeException {

	public BadGatewayException(String detail) {
		super(detail);
	}

}
