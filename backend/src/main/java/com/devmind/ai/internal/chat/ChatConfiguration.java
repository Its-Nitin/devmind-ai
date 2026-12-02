package com.devmind.ai.internal.chat;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.internal.persistence.LlmCallQueries;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Wires the {@link ChatModelPort}: the provider's {@link ChatModelClient}, the structured pipeline, and the audit
 * decorator on top. With {@code devmind.ai.chat.provider=fake}, the test sources supply the client (AI-11).
 */
@Configuration(proxyBeanMethods = false)
class ChatConfiguration {

    @Bean
    StructuredChatModel structuredChatModel(
            ChatModelClient client, ChatProperties properties, AiDebugProperties debug, Environment environment) {
        if (debug.debugLogPrompts() && !environment.matchesProfiles("local")) {
            throw new IllegalStateException(
                    "devmind.ai.debug-log-prompts is allowed only with the local profile (AI-13, OBS-3)");
        }
        return new StructuredChatModel(
                client, properties, debug.debugLogPrompts(), StructuredChatModel.Sleeper.threadSleep());
    }

    @Bean
    AuditingChatModelPort chatModelPort(
            StructuredChatModel structuredChatModel,
            LlmCallQueries queries,
            PlatformTransactionManager transactionManager,
            MeterRegistry meters,
            Clock clock) {
        return new AuditingChatModelPort(structuredChatModel, queries, transactionManager, meters, clock);
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "devmind.ai.chat", name = "provider", havingValue = "ollama")
    static class Ollama {

        @Bean
        OllamaChatAdapter ollamaChatAdapter(ChatProperties properties) {
            return new OllamaChatAdapter(new ChatHttp(properties), properties);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnProperty(prefix = "devmind.ai.chat", name = "provider", havingValue = "openai-compatible")
    static class OpenAiCompatible {

        @Bean
        OpenAiCompatibleChatAdapter openAiCompatibleChatAdapter(ChatProperties properties) {
            return new OpenAiCompatibleChatAdapter(new ChatHttp(properties), properties);
        }
    }
}
