package com.devmind.retrieval.internal.application;

import static com.devmind.retrieval.RetrieverName.LEXICAL;
import static com.devmind.retrieval.RetrieverName.SYMBOL;
import static com.devmind.retrieval.RetrieverName.VECTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.FusedCandidate;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.retrieval.RetrieverRun;
import com.devmind.shared.NotFoundException;
import com.devmind.support.IntegrationTest;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Hybrid retrieval end to end: analysis, three retrievers, RRF and packing (M3 step 4), on Testcontainers. */
@IntegrationTest
class RetrievalServiceTest {

    @TempDir
    Path temp;

    private final ApplicationContext context;
    private final JdbcClient jdbc;
    private final RetrievalApi retrieval;

    private RetrievalFixture fixture;

    @Autowired
    RetrievalServiceTest(ApplicationContext context, JdbcClient jdbc, RetrievalApi retrieval) {
        this.context = context;
        this.jdbc = jdbc;
        this.retrieval = retrieval;
    }

    @BeforeEach
    void indexFixture() {
        fixture = RetrievalFixture.index(context, jdbc, temp);
    }

    @AfterEach
    void closeFixture() {
        fixture.close();
    }

    @Test
    void fusesAllThreeRetrieversIntoPackedEvidence() {
        // When
        RetrievalResult result = retrieval.retrieve(
                fixture.projectId(), fixture.before(), "What does findOwnerById return?", retrieval.defaultConfig());

        // Then
        assertThat(result.commitSha()).isEqualTo(fixture.before());
        assertThat(result.diagnostics().runs())
                .extracting(RetrieverRun::retriever, RetrieverRun::status)
                .containsExactly(
                        org.assertj.core.groups.Tuple.tuple(LEXICAL, RetrieverRun.Status.OK),
                        org.assertj.core.groups.Tuple.tuple(VECTOR, RetrieverRun.Status.OK),
                        org.assertj.core.groups.Tuple.tuple(SYMBOL, RetrieverRun.Status.OK));
        assertThat(result.diagnostics().identifierTokens()).containsExactly("findOwnerById");
        Evidence first = result.evidence().getFirst();
        assertThat(first.evidenceId()).isEqualTo("E1");
        assertThat(first.symbol()).isEqualTo("com.acme.OwnerService#findOwnerById(int)");
        assertThat(first.ranks()).containsKeys(LEXICAL, VECTOR, SYMBOL);
        assertThat(first.exactSymbolHit()).isTrue();
        assertThat(first.bestVectorSimilarity()).isNotNull();
        assertThat(first.content()).contains("return repository.load(id);");
        assertThat(result.evidence())
                .extracting(Evidence::evidenceId)
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(
                                1, result.evidence().size())
                        .mapToObj(i -> "E" + i)
                        .toList());
        assertThat(result.evidence().size())
                .isLessThanOrEqualTo(retrieval.defaultConfig().finalK());
        assertThat(result.diagnostics().packedTokens())
                .isPositive()
                .isLessThanOrEqualTo(retrieval.defaultConfig().contextBudgetTokens());
    }

    @Test
    void listsTheWholeFusedRankingAsCandidates() {
        // When
        RetrievalResult result = retrieval.retrieve(
                fixture.projectId(), fixture.before(), "What does findOwnerById return?", retrieval.defaultConfig());

        // Then
        assertThat(result.candidates())
                .hasSizeGreaterThanOrEqualTo(result.evidence().size());
        assertThat(result.candidates())
                .extracting(FusedCandidate::fusedScore)
                .isSortedAccordingTo((a, b) -> Double.compare(b, a));
        assertThat(result.candidates().getFirst().chunkId())
                .isEqualTo(result.evidence().getFirst().chunkIds().getFirst());
    }

    @Test
    void returnsTheSameResultEveryTime() {
        // When
        RetrievalResult first = retrieval.retrieve(
                fixture.projectId(), fixture.after(), "how is the invoice total computed", retrieval.defaultConfig());
        RetrievalResult second = retrieval.retrieve(
                fixture.projectId(), fixture.after(), "how is the invoice total computed", retrieval.defaultConfig());

        // Then: everything but the timings
        assertThat(second.evidence()).isEqualTo(first.evidence());
        assertThat(second.candidates()).isEqualTo(first.candidates());
    }

    @Test
    void runsOnlyTheRetrieversTheConfigEnables() {
        // Given
        RetrievalConfig lexicalOnly = retrieval.defaultConfig().withRetrievers(Set.of(LEXICAL));

        // When
        RetrievalResult result =
                retrieval.retrieve(fixture.projectId(), fixture.before(), "find owner by id", lexicalOnly);

        // Then
        assertThat(result.diagnostics().runs())
                .extracting(RetrieverRun::retriever)
                .containsExactly(LEXICAL);
        assertThat(result.evidence())
                .allSatisfy(evidence -> assertThat(evidence.ranks()).containsOnlyKeys(LEXICAL));
        assertThat(result.evidence())
                .allSatisfy(
                        evidence -> assertThat(evidence.bestVectorSimilarity()).isNull());
    }

    @Test
    void acceptsAnUnambiguousShaPrefix() {
        // When
        RetrievalResult result = retrieval.retrieve(
                fixture.projectId(), fixture.before().substring(0, 10), "owner", retrieval.defaultConfig());

        // Then
        assertThat(result.commitSha()).isEqualTo(fixture.before());
    }

    @Test
    void failsForACommitThatWasNeverIndexed() {
        assertThatThrownBy(() ->
                        retrieval.retrieve(fixture.projectId(), "f".repeat(40), "owner", retrieval.defaultConfig()))
                .isInstanceOf(NotFoundException.class)
                .hasFieldOrPropertyWithValue("code", "revision-not-found");
    }

    @Test
    void findsNothingWhenNothingMatches() {
        // Given: no retriever but symbol, and no identifier in the question
        RetrievalConfig symbolOnly = retrieval.defaultConfig().withRetrievers(Set.of(SYMBOL));

        // When
        RetrievalResult result = retrieval.retrieve(
                fixture.projectId(), fixture.before(), "which email provider sends reminders", symbolOnly);

        // Then
        assertThat(result.evidence()).isEmpty();
        assertThat(result.candidates()).isEqualTo(List.of());
        assertThat(result.diagnostics().packedTokens()).isZero();
    }
}
