package com.devmind.ai.internal.schema;

import com.devmind.ai.OutputSchemas;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Wires {@link OutputSchemas}. */
@Configuration(proxyBeanMethods = false)
class SchemaConfiguration {

    @Bean
    RecordSchemaGenerator outputSchemas() {
        return new RecordSchemaGenerator();
    }
}
