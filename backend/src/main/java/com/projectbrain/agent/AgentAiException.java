package com.projectbrain.agent;

/** Carries only a safe code from the AI service, never prompt or provider text. */
public class AgentAiException extends RuntimeException {

	private final String code;

	private final transient AgentAiClient.Usage usage;

	public AgentAiException(String code) {
		this(code, null);
	}

	public AgentAiException(String code, AgentAiClient.Usage usage) {
		super(code);
		this.code = code;
		this.usage = usage;
	}

	public String code() {
		return code;
	}

	/** Tokens spent before the failure, when the AI service reported them. */
	public AgentAiClient.Usage usage() {
		return usage;
	}

}
