package io.aevumpay.agent;

import org.springframework.http.HttpStatus;

/** HTTP 429 from the agent gas/LLM protection (rate limits, gas floor). */
public class RateLimitedException extends io.aevumpay.common.ApiException {

    private final long retryAfterSeconds;

    public RateLimitedException(String code, String message, long retryAfterSeconds) {
        super(HttpStatus.TOO_MANY_REQUESTS, code, message);
        this.retryAfterSeconds = retryAfterSeconds;
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
