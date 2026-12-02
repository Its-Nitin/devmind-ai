package com.devmind.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * The chat client for integration tests: {@link FakeChatModel}, never a model (AI-11). The {@code test} profile sets
 * {@code devmind.ai.chat.provider=fake}, so main code registers no adapter next to it.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FakeChatModelConfiguration {

    @Bean
    FakeChatModel fakeChatModel() {
        return new FakeChatModel();
    }
}
