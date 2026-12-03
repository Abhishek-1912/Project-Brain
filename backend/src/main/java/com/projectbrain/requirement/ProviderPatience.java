package com.projectbrain.requirement;

import java.time.Duration;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Supplier;

import com.projectbrain.requirement.AiServiceClient.AiUsage;
import com.projectbrain.requirement.AiServiceClient.GeneratedResult;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Waits and asks again when the provider says "not now": a free plan allows only so much a minute, and a busy model
 * usually answers a little later. Gives up after a few tries, which also covers a daily limit.
 */
@Component
class ProviderPatience {

	private static final Set<String> PASSING = Set.of("RATE_LIMITED", "PROVIDER_BUSY");

	private final Duration wait;

	private final int retries;

	ProviderPatience(@Value("${app.ai.retry-wait:65s}") Duration wait, @Value("${app.ai.retries:5}") int retries) {
		this.wait = wait;
		this.retries = retries;
	}

	/** spent receives the tokens of a refused try, so they are still counted. Call outside any transaction. */
	GeneratedResult call(Supplier<GeneratedResult> request, Consumer<AiUsage> spent) {
		for (int attempt = 0;; attempt++) {
			try {
				return request.get();
			}
			catch (AiServiceException ex) {
				if (attempt >= retries || !PASSING.contains(ex.code()) || !pause()) {
					throw ex;
				}
				AiUsage usage = ex.usage();
				if (usage != null && usage.inputTokens() + usage.outputTokens() > 0) {
					spent.accept(usage);
				}
			}
		}
	}

	private boolean pause() {
		try {
			Thread.sleep(wait.toMillis());
			return true;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

}
