package com.devmind.ai.internal.prompt;

import com.devmind.ai.PromptRegistry;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.io.support.ResourcePatternResolver;

/** Wires the {@link PromptRegistry}; creating it parses every template, so a broken one stops startup (AI-1). */
@Configuration(proxyBeanMethods = false)
class PromptConfiguration {

    @Bean
    ClasspathPromptRegistry promptRegistry(ResourcePatternResolver resources) {
        return new ClasspathPromptRegistry(resources);
    }
}
