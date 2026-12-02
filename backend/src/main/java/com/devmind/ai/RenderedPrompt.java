package com.devmind.ai;

/**
 * A prompt ready to send: the system and user messages rendered from one versioned template (AI-1).
 *
 * @param system the system message: rules only, never repository content or the user's question (AI-6)
 * @param user the user message
 * @param ref the template both messages came from, recorded with the call (AI-2)
 */
public record RenderedPrompt(String system, String user, PromptRef ref) {}
