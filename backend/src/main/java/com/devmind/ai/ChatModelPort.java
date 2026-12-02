package com.devmind.ai;

/**
 * The only way to call a chat model (ADR-0006, AI-2). Each call writes one {@code llm_call} audit row with usage,
 * latency, model, prompt version and outcome, but never prompt or response content (AI-13).
 *
 * <p>Model failures don't throw: they come back as a {@link StructuredResult} with outcome {@code TIMEOUT}, {@code
 * ERROR} or {@code INVALID_OUTPUT}, so callers can degrade (AI-4). Bad arguments throw {@link
 * IllegalArgumentException}.
 */
public interface ChatModelPort {

    /** Sends {@code request} and returns the parsed answer, or why there is none. */
    <T> StructuredResult<T> generate(StructuredRequest<T> request);
}
