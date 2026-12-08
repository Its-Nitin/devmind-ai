package com.devmind.ai.internal.chat;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.internal.persistence.LlmCallQueries;
import com.devmind.ai.internal.prompt.ClasspathPromptRegistry;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import java.time.Clock;
import java.util.Locale;
import org.hibernate.validator.HibernateValidator;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;
import org.springframework.core.env.Environment;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * Wires the {@link ChatModelPort}: the provider's {@link ChatModelClient}, the structured pipeline, and the audit
 * decorator on top. With {@code devmind.ai.chat.provider=fake}, the test sources supply the client (AI-11).
 */
@Configuration(proxyBeanMethods = false)
class ChatConfiguration {

    @Bean
    StructuredChatModel structuredChatModel(
            ChatModelClient client,
            ChatProperties properties,
            ClasspathPromptRegistry prompts,
            AiDebugProperties debug,
            Environment environment) {
        if (debug.debugLogPrompts() && !environment.matchesProfiles("local")) {
            throw new IllegalStateException(
                    "devmind.ai.debug-log-prompts is allowed only with the local profile (AI-13, OBS-3)");
        }
        return new StructuredChatModel(
                client,
                properties,
                outputValidator(),
                prompts,
                debug.debugLogPrompts(),
                StructuredChatModel.Sleeper.threadSleep());
    }

    /**
     * Validates model output with English messages whatever the server's locale, so repair calls and reports read the
     * same everywhere. Not a bean: the app's own validator stays as Spring Boot configures it.
     */
    static Validator outputValidator() {
        ValidatorFactory factory = Validation.byProvider(HibernateValidator.class)
                .configure()
                .defaultLocale(Locale.ENGLISH)
                .locales(Locale.ENGLISH)
                .buildValidatorFactory();
        return factory.getValidator();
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

    /** The evaluation response cache on top of the audited port, in the {@code eval} profile only (ADR-0006). */
    @Configuration(proxyBeanMethods = false)
    @Profile("eval")
    static class EvaluationCache {

        @Bean
        @Primary
        CachingChatModelPort cachingChatModelPort(
                AuditingChatModelPort chatModelPort,
                ChatProperties chat,
                ResponseCacheProperties settings,
                JsonMapper json,
                Clock clock) {
            return new CachingChatModelPort(chatModelPort, chat, settings, json, clock);
        }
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
