package com.devmind.evaluation.internal.report;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.evaluation.internal.domain.Dataset;
import com.devmind.evaluation.internal.domain.DatasetValidator;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.core.JacksonException;

class DatasetFileTest {

    /** The committed benchmark; tests run with {@code backend/} as the working directory. */
    private static final Path COMMITTED = Path.of("../evaluation/datasets/qa-petclinic-rest.yaml");

    @TempDir
    Path temp;

    @Test
    void readsAndValidatesTheCommittedBenchmark() {
        // When
        DatasetFile.Loaded loaded = new DatasetFile().read(COMMITTED);

        // Then: every label edit keeps the file loadable and valid
        Dataset dataset = loaded.dataset();
        assertThatCode(() -> DatasetValidator.validate(dataset)).doesNotThrowAnyException();
        assertThat(dataset.target()).isEqualTo("petclinic-rest");
        assertThat(dataset.questions()).isNotEmpty();
        assertThat(loaded.sha256()).matches("[0-9a-f]{64}");
    }

    @Test
    void hashesTheFileBytes() throws IOException {
        // Given
        Path file = write("datasetVersion: 1\ntarget: t\nrevision: r\nquestions: []\n");

        // When / Then: SHA-256 of exactly those bytes
        assertThat(new DatasetFile().read(file).sha256())
                .isEqualTo(DatasetFile.sha256(Files.readAllBytes(file)))
                .isNotEqualTo(DatasetFile.sha256("other".getBytes(StandardCharsets.UTF_8)));
    }

    @Test
    void rejectsUnknownKeysSoATypoCantDefaultSilently() throws IOException {
        // Given
        Path file = write("""
                datasetVersion: 1
                target: t
                revision: r
                questions:
                  - id: q1
                    category: abstention
                    split: dev
                    question: "?"
                    expected: []
                    mustAbstian: true
                """);

        // When / Then
        assertThatThrownBy(() -> new DatasetFile().read(file))
                .isInstanceOf(JacksonException.class)
                .hasMessageContaining("mustAbstian");
    }

    private Path write(String yaml) throws IOException {
        Path file = temp.resolve("d.yaml");
        Files.writeString(file, yaml, StandardCharsets.UTF_8);
        return file;
    }
}
