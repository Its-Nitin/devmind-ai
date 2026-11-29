package com.devmind.evaluation.internal.domain;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.evaluation.internal.domain.Dataset.Expected;
import com.devmind.evaluation.internal.domain.Dataset.Question;
import com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class DatasetValidatorTest {

    private static final String SHA = "5180cc9bd0163393c4e628bedc1bc4c27cfaab1b";
    private static final Expected FILE = new Expected("src/A.java", "A#run()", "3-9");

    @Test
    void acceptsAWellFormedDataset() {
        assertThatCode(() -> DatasetValidator.validate(dataset(
                        question("q001", "symbol_lookup", "dev", null, false, List.of(FILE)),
                        question("q002", "abstention", "holdout", SHA, true, List.of()))))
                .doesNotThrowAnyException();
    }

    @Test
    void listsEveryProblemByQuestionId() {
        // Given
        Dataset dataset = dataset(
                question("q001", "lookup", "dev", null, false, List.of(FILE)),
                question("q001", "explanation", "test", "main", false, List.of(FILE)),
                question("q003", "abstention", "dev", null, true, List.of(FILE)),
                question("q004", "explanation", "dev", null, false, List.of()),
                question(
                        "q005",
                        "explanation",
                        "dev",
                        null,
                        false,
                        List.of(new Expected("/etc/passwd", null, null), new Expected("a/../b", null, "x"))));

        // When / Then
        assertThatThrownBy(() -> DatasetValidator.validate(dataset))
                .isInstanceOf(DatasetInvalidException.class)
                .hasMessageContaining("q001: unknown category 'lookup'")
                .hasMessageContaining("q001: the id is used twice")
                .hasMessageContaining("q001: split must be dev or holdout, not 'test'")
                .hasMessageContaining("q001: revision must be a full lowercase commit SHA")
                .hasMessageContaining("q003: a question that must abstain can't expect evidence")
                .hasMessageContaining("q004: a question that doesn't abstain needs expected evidence")
                .hasMessageContaining("q005: '/etc/passwd' isn't a repository-relative path")
                .hasMessageContaining("q005: 'a/../b' isn't a repository-relative path")
                .hasMessageContaining("q005: lines must look like 12-20 or 12, not 'x'");
    }

    @Test
    void checksTheDatasetHeader() {
        assertThatThrownBy(() -> DatasetValidator.validate(new Dataset(0, " ", "HEAD", List.of())))
                .isInstanceOf(DatasetInvalidException.class)
                .hasMessageContaining("datasetVersion must be at least 1")
                .hasMessageContaining("target is missing")
                .hasMessageContaining("revision must be a full lowercase commit SHA")
                .hasMessageContaining("there are no questions");
    }

    private static Dataset dataset(Question... questions) {
        return new Dataset(1, "petclinic-rest", SHA, List.of(questions));
    }

    private static Question question(
            String id,
            String category,
            String split,
            @Nullable String revision,
            boolean mustAbstain,
            List<Expected> expected) {
        return new Question(id, category, split, revision, "What is it?", expected, mustAbstain, null);
    }
}
