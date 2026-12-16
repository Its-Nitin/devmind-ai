package com.devmind.indexing.internal.application;

import com.devmind.indexing.internal.domain.EdgeResolver;
import com.devmind.indexing.internal.parsing.JavaSymbolSolverEdgeResolver;
import java.time.Clock;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The edge resolver (ADR-0004, M5 step 1), built here so the parsing layer needs no Spring configuration. */
@Configuration(proxyBeanMethods = false)
class EdgeResolverConfiguration {

    @Bean
    EdgeResolver edgeResolver(Clock clock, IndexingProperties properties) {
        return new JavaSymbolSolverEdgeResolver(clock, properties.edgeFileBudget());
    }
}
