package com.devmind.evaluation.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException;
import com.devmind.evaluation.internal.domain.ImpactDataset.Case;
import com.devmind.evaluation.internal.report.DatasetFile;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;

class ImpactDatasetValidatorTest {

    private static final String BASE = "b".repeat(40);

    private static Case item(String id, String head) {
        return new Case(id, head, "condition-flip", "p.patch", List.of("com.x.A#f()"), "f.txt", null, null);
    }

    @Test
    void acceptsTheCommittedPetClinicDataset() {
        // Given: the dataset step 12 runs, read as the runner reads it (unknown keys fail)
        Path file = Path.of("../evaluation/datasets/impact-petclinic-rest.yaml");

        // When
        ImpactDataset dataset = new DatasetFile().readImpact(file).dataset();

        // Then: valid, and every patch and failing-tests file is there
        ImpactDatasetValidator.validate(dataset);
        assertThat(dataset.cases()).hasSize(14);
        assertThat(dataset.cases()).allSatisfy(item -> {
            assertThat(Path.of("..").resolve(item.patch())).isRegularFile();
            assertThat(Path.of("..").resolve(item.failingTests())).isRegularFile();
        });
        assertThat(dataset.cases().stream().filter(Case::testGapExpected).map(Case::id))
                .containsExactly("i10");
        assertThat(Files.exists(Path.of("../evaluation/impact/prepare-heads.ps1")))
                .isTrue();
    }

    @Test
    void reportsEveryProblem() {
        ImpactDataset dataset = new ImpactDataset(
                1,
                "",
                "short",
                List.of(
                        item("i01", BASE),
                        item("i01", "c".repeat(40)),
                        item("x2", "d".repeat(40)),
                        new Case("i03", "C".repeat(40), "Bad Kind", "", List.of(), "", null, true)));

        assertThatThrownBy(() -> ImpactDatasetValidator.validate(dataset))
                .isInstanceOf(DatasetInvalidException.class)
                .hasMessageContaining("datasetVersion must be at least 2")
                .hasMessageContaining("target is missing")
                .hasMessageContaining("baseRevision must be a full lowercase commit SHA")
                .hasMessageContaining("i01: duplicate id")
                .hasMessageContaining("a case id must look like i01: x2")
                .hasMessageContaining("i03: headCommit must be a full lowercase commit SHA")
                .hasMessageContaining("i03: kind must be lowercase words")
                .hasMessageContaining("i03: patch is missing")
                .hasMessageContaining("i03: expectedChangedSymbols is empty");
    }

    @Test
    void refusesAHeadThatIsTheBaseOrRepeats() {
        ImpactDataset dataset = new ImpactDataset(
                2, "t", BASE, List.of(item("i01", BASE), item("i02", "c".repeat(40)), item("i03", "c".repeat(40))));

        assertThatThrownBy(() -> ImpactDatasetValidator.validate(dataset))
                .hasMessageContaining("i01: headCommit is the base revision")
                .hasMessageContaining("i03: headCommit repeats another case's");
    }
}
