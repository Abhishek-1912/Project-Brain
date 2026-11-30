package com.projectbrain.agent;

/** An agent handed in something the output kind does not allow. The message never repeats the content. */
class InvalidSubmissionException extends RuntimeException {

	InvalidSubmissionException(String message) {
		super(message);
	}

}
