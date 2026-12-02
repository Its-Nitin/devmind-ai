/**
 * AI module: the ports through which every model call goes (ADR-0006, AI-2), with provider adapters in {@code
 * internal}. Provider SDK and HTTP types never leave {@code internal} (ARCH-8).
 *
 * <p>Public API: {@link com.devmind.ai.EmbeddingPort}, which turns text into vectors for one {@link
 * com.devmind.ai.EmbeddingModelRef}, and {@link com.devmind.ai.ChatModelPort}, which returns structured output and
 * audits every call in {@code llm_call}. The prompt registry arrives in M4 step 2.
 */
@NullMarked
package com.devmind.ai;

import org.jspecify.annotations.NullMarked;
