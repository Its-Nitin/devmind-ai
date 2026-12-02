package com.devmind.ai.internal.chat;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * {@code devmind.ai.debug-log-prompts}: logs chat prompts and responses at DEBUG. Allowed only with the {@code local}
 * profile; {@link ChatConfiguration} refuses to start otherwise (AI-13, OBS-3).
 *
 * @param debugLogPrompts whether prompt and response content is logged
 */
@ConfigurationProperties("devmind.ai")
record AiDebugProperties(@DefaultValue("false") boolean debugLogPrompts) {}
