/**
 * Chat adapters and the pipeline behind {@link com.devmind.ai.ChatModelPort}: Ollama's native API and an
 * OpenAI-compatible API over the JDK HTTP client, at most one retry, JSON parsing, and the {@code llm_call} audit. No
 * HTTP or provider type leaves this package (ARCH-7, ARCH-8).
 */
@NullMarked
package com.devmind.ai.internal.chat;

import org.jspecify.annotations.NullMarked;
