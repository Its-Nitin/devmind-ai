package com.devmind.evaluation.internal.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.evaluation.internal.application.EvaluationProperties.Split;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** The shipped {@code application-eval.yaml} binds, and its relative paths point at the repository's files. */
class EvaluationPropertiesTest {

    @Test
    void bindsTheShippedEvalDefaultsWithRelativePathsThatResolveFromBackend() {
        // Given: the eval profile's file plus the one property every run names
        StandardEnvironment environment = new StandardEnvironment();
        try {
            new YamlPropertySourceLoader()
                    .load("application-eval.yaml", new ClassPathResource("application-eval.yaml"))
                    .forEach(environment.getPropertySources()::addFirst);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
        environment
                .getPropertySources()
                .addFirst(new MapPropertySource(
                        "run", Map.of("devmind.evaluation.project-id", "5a836beb-d055-4e64-a227-5319d5bde81c")));

        // When
        EvaluationProperties settings = new Binder(ConfigurationPropertySources.get(environment))
                .bind("devmind.evaluation", EvaluationProperties.class)
                .get();

        // Then: tests run in backend/, like spring-boot:run
        assertThat(settings.split()).isEqualTo(Split.DEV);
        assertThat(settings.configName()).isEqualTo("hybrid");
        assertThat(settings.datasetPath()).isEqualTo(Path.of("../evaluation/datasets/qa-petclinic-rest.yaml"));
        assertThat(Files.isRegularFile(settings.datasetPath())).isTrue();
        assertThat(Files.isDirectory(settings.repositoryPath().resolve("evaluation")))
                .isTrue();
        assertThat(settings.reportsPath()).isEqualTo(Path.of("../evaluation/reports"));
    }

    @Test
    void includesQuestionsBySplit() {
        assertThat(Split.DEV.includes("dev")).isTrue();
        assertThat(Split.DEV.includes("holdout")).isFalse();
        assertThat(Split.HOLDOUT.includes("holdout")).isTrue();
        assertThat(Split.ALL.includes("dev")).isTrue();
        assertThat(Split.ALL.includes("holdout")).isTrue();
    }
}
