package com.devmind.ai.internal.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.internal.persistence.LlmCallQueries;
import com.devmind.ai.internal.prompt.ClasspathPromptRegistry;
import com.devmind.support.FakeChatModel;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.ConfigurableEnvironment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.SimpleDriverDataSource;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * SPRING-1: chat configuration is validated at startup, the provider decides which adapter exists, the shipped
 * defaults are ADR-0006's, and the prompt debug flag is refused outside {@code local} (AI-13).
 */
class ChatPropertiesTest {

    private final ApplicationContextRunner context = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(PropertiesConfiguration.class)
            .withInitializer(started -> loadApplicationYaml(started.getEnvironment()));

    @Test
    void shipsTheLocalOllamaModelByDefault() {
        context.run(started -> {
            assertThat(started).hasNotFailed();
            ChatProperties properties = started.getBean(ChatProperties.class);
            assertThat(properties.provider()).isEqualTo(ChatProperties.Provider.OLLAMA);
            assertThat(properties.model()).isEqualTo("qwen2.5-coder:7b");
            assertThat(properties.structuredOutput()).isEqualTo(ChatProperties.StructuredOutput.JSON_SCHEMA);
            assertThat(properties.hasApiKey()).isFalse();
            assertThat(started.getBean(ChatModelClient.class)).isInstanceOf(OllamaChatAdapter.class);
            assertThat(started).hasSingleBean(ChatModelPort.class);
        });
    }

    @Test
    void wiresTheOpenAiCompatibleAdapter() {
        context.withPropertyValues(
                        "devmind.ai.chat.provider=openai-compatible",
                        "devmind.ai.chat.base-url=http://localhost:11434/v1")
                .run(started -> assertThat(started.getBean(ChatModelClient.class))
                        .isInstanceOf(OpenAiCompatibleChatAdapter.class));
    }

    @Test
    void wiresNoAdapterForTheFakeProvider() {
        context.withPropertyValues("devmind.ai.chat.provider=fake")
                .withBean(FakeChatModel.class)
                .run(started ->
                        assertThat(started.getBean(ChatModelClient.class)).isInstanceOf(FakeChatModel.class));
    }

    @Test
    void neverPrintsTheApiKey() {
        context.withPropertyValues("devmind.ai.chat.api-key=not-a-real-key").run(started -> {
            ChatProperties properties = started.getBean(ChatProperties.class);
            assertThat(properties.hasApiKey()).isTrue();
            assertThat(properties.toString()).contains("apiKey=<set>").doesNotContain("not-a-real-key");
        });
    }

    @Test
    void refusesPromptLoggingOutsideTheLocalProfile() {
        context.withPropertyValues("devmind.ai.debug-log-prompts=true")
                .run(started -> assertThat(started)
                        .hasFailed()
                        .getFailure()
                        .rootCause()
                        .hasMessageContaining("only with the local profile"));
    }

    @Test
    void allowsPromptLoggingWithTheLocalProfile() {
        context.withPropertyValues("devmind.ai.debug-log-prompts=true", "spring.profiles.active=local")
                .run(started -> assertThat(started).hasNotFailed());
    }

    @Test
    void startupFailsForANonHttpBaseUrl() {
        context.withPropertyValues("devmind.ai.chat.base-url=file:///etc/passwd")
                .run(started ->
                        assertThat(started).hasFailed().getFailure().rootCause().hasMessageContaining("base-url"));
    }

    @Test
    void startupFailsForATooSmallContextWindow() {
        context.withPropertyValues("devmind.ai.chat.context-window=100")
                .run(started -> assertThat(started).hasFailed());
    }

    private static void loadApplicationYaml(ConfigurableEnvironment environment) {
        try {
            new YamlPropertySourceLoader()
                    .load("application.yaml", new ClassPathResource("application.yaml"))
                    .forEach(environment.getPropertySources()::addLast);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties({ChatProperties.class, AiDebugProperties.class})
    @Import(ChatConfiguration.class)
    static class PropertiesConfiguration {

        @Bean
        MeterRegistry meterRegistry() {
            return new SimpleMeterRegistry();
        }

        @Bean
        LlmCallQueries llmCallQueries() {
            return new LlmCallQueries(JdbcClient.create(new SimpleDriverDataSource()));
        }

        @Bean
        PlatformTransactionManager transactionManager() {
            return new DataSourceTransactionManager(new SimpleDriverDataSource());
        }

        @Bean
        Clock clock() {
            return Clock.systemUTC();
        }

        @Bean
        ClasspathPromptRegistry promptRegistry() {
            return new ClasspathPromptRegistry(new PathMatchingResourcePatternResolver());
        }
    }
}
