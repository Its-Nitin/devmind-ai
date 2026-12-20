package com.devmind.retrieval.internal.domain;

import static com.devmind.retrieval.RetrieverName.LEXICAL;
import static com.devmind.retrieval.RetrieverName.SYMBOL;
import static com.devmind.retrieval.RetrieverName.VECTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.Via;
import com.devmind.retrieval.internal.domain.EvidencePacker.Expansion;
import com.devmind.retrieval.internal.domain.EvidencePacker.Packed;
import com.devmind.retrieval.internal.domain.EvidencePacker.Signals;
import com.devmind.retrieval.internal.domain.RrfFusion.Fused;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class EvidencePackerTest {

    private static final Signals NO_SIGNALS = new Signals(Map.of(), Set.of());

    /** Lines "line 1" .. "line 30" of A.java. */
    private static final String FILE =
            IntStream.rangeClosed(1, 30).mapToObj(i -> "line " + i).collect(Collectors.joining("\n"));

    @Test
    void packsInFusedOrderWithContiguousIds() {
        // Given
        ChunkDetail a = chunk(1, "A.java", 10L, 1, 3);
        ChunkDetail b = chunk(2, "B.java", 20L, 1, 3);
        ChunkDetail c = chunk(3, "C.java", null, 1, 3);

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), c, Map.of(LEXICAL, 2), a, Map.of(VECTOR, 1), b),
                details(a, b, c),
                Map.of(),
                NO_SIGNALS,
                12,
                10_000);

        // Then
        assertThat(packed.evidence()).extracting(Evidence::evidenceId).containsExactly("E1", "E2", "E3");
        assertThat(packed.evidence()).extracting(Evidence::path).containsExactly("C.java", "A.java", "B.java");
        assertThat(packed.evidence().getFirst().symbol()).isNull();
        assertThat(packed.evidence().get(1).symbol()).isEqualTo("key-10");
        assertThat(packed.tokens())
                .isEqualTo(EvidencePacker.estimate(c.header(), c.content()) * 3); // all three are the same size
    }

    @Test
    void stopsAtFinalK() {
        // Given
        ChunkDetail a = chunk(1, "A.java", 10L, 1, 3);
        ChunkDetail b = chunk(2, "B.java", 20L, 1, 3);

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), a, Map.of(LEXICAL, 2), b), details(a, b), Map.of(), NO_SIGNALS, 1, 10_000);

        // Then
        assertThat(packed.evidence()).extracting(Evidence::path).containsExactly("A.java");
    }

    @Test
    void skipsAChunkThatWouldOverrunTheBudgetAndKeepsPackingSmallerOnes() {
        // Given: a big chunk between two small ones
        ChunkDetail small = chunk(1, "A.java", 10L, 1, 2);
        ChunkDetail big = new ChunkDetail(2, "B.java", 20L, "key-20", 1, 200, "B.java", "x".repeat(4000));
        ChunkDetail alsoSmall = chunk(3, "C.java", 30L, 1, 2);
        int budget = EvidencePacker.estimate(small.header(), small.content()) * 2;

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), small, Map.of(LEXICAL, 2), big, Map.of(LEXICAL, 3), alsoSmall),
                details(small, big, alsoSmall),
                Map.of(),
                NO_SIGNALS,
                12,
                budget);

        // Then
        assertThat(packed.evidence()).extracting(Evidence::path).containsExactly("A.java", "C.java");
        assertThat(packed.tokens()).isLessThanOrEqualTo(budget);
    }

    @Test
    void mergesOverlappingChunksOfTheSameSymbolIntoOneRangeReslicedFromTheFile() {
        // Given: two windows of one long method, lines 1-12 and 10-20, and the vector retriever's similarities
        ChunkDetail first = chunk(1, "A.java", 10L, 1, 12);
        ChunkDetail second = chunk(2, "A.java", 10L, 10, 20);
        Signals signals = new Signals(Map.of(1L, 0.5, 2L, 0.75), Set.of(2L));

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 3), first, Map.of(LEXICAL, 5, VECTOR, 1, SYMBOL, 1), second),
                details(first, second),
                Map.of("A.java", FILE),
                signals,
                12,
                10_000);

        // Then
        assertThat(packed.evidence()).singleElement().satisfies(evidence -> {
            assertThat(evidence.evidenceId()).isEqualTo("E1");
            assertThat(evidence.chunkIds()).containsExactly(1L, 2L);
            assertThat(evidence.startLine()).isEqualTo(1);
            assertThat(evidence.endLine()).isEqualTo(20);
            assertThat(evidence.content()).isEqualTo(lines(1, 20));
            assertThat(evidence.ranks()).containsExactly(entry(LEXICAL, 3), entry(VECTOR, 1), entry(SYMBOL, 1));
            assertThat(evidence.bestVectorSimilarity()).isEqualTo(0.75);
            assertThat(evidence.exactSymbolHit()).isTrue();
        });
        assertThat(packed.tokens()).isEqualTo(EvidencePacker.estimate("A.java", lines(1, 20)));
    }

    @Test
    void replacesAnElidedTypeHeaderWithTheRealSourceWhenItMerges() {
        // Given: a type's header chunk (bodies elided) and its whole-type chunk, same symbol and lines
        ChunkDetail header = new ChunkDetail(1, "A.java", 10L, "key-10", 1, 5, "A.java", "line 1\n  m() …\nline 5");
        ChunkDetail whole = chunk(2, "A.java", 10L, 1, 5);

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), header, Map.of(LEXICAL, 2), whole),
                details(header, whole),
                Map.of("A.java", FILE),
                NO_SIGNALS,
                12,
                10_000);

        // Then
        assertThat(packed.evidence())
                .singleElement()
                .satisfies(evidence -> assertThat(evidence.content()).isEqualTo(lines(1, 5)));
    }

    @Test
    void keepsOverlappingChunksOfDifferentSymbolsApart() {
        // Given: a small type's whole chunk and one of its methods
        ChunkDetail type = chunk(1, "A.java", 10L, 1, 20);
        ChunkDetail method = chunk(2, "A.java", 11L, 5, 8);

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), type, Map.of(LEXICAL, 2), method),
                details(type, method),
                Map.of(),
                NO_SIGNALS,
                12,
                10_000);

        // Then
        assertThat(packed.evidence()).extracting(Evidence::chunkIds).containsExactly(List.of(1L), List.of(2L));
    }

    @Test
    void doesNotMergeChunksThatOnlyTouch() {
        // Given
        ChunkDetail first = chunk(1, "A.java", null, 1, 10);
        ChunkDetail next = chunk(2, "A.java", null, 11, 20);

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), first, Map.of(LEXICAL, 2), next),
                details(first, next),
                Map.of(),
                NO_SIGNALS,
                12,
                10_000);

        // Then
        assertThat(packed.evidence()).hasSize(2);
    }

    @Test
    void skipsAMergeThatWouldOverrunTheBudget() {
        // Given: the merge would grow the item to 20 lines, past the budget
        ChunkDetail first = chunk(1, "A.java", 10L, 1, 12);
        ChunkDetail second = chunk(2, "A.java", 10L, 10, 20);
        int budget = EvidencePacker.estimate(first.header(), first.content());

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), first, Map.of(LEXICAL, 2), second),
                details(first, second),
                Map.of("A.java", FILE),
                NO_SIGNALS,
                12,
                budget);

        // Then
        assertThat(packed.evidence()).singleElement().satisfies(evidence -> {
            assertThat(evidence.chunkIds()).containsExactly(1L);
            assertThat(evidence.endLine()).isEqualTo(12);
        });
    }

    @Test
    void skipsFusedChunksWithoutDetails() {
        // Given
        ChunkDetail a = chunk(1, "A.java", 10L, 1, 3);
        ChunkDetail gone = chunk(2, "B.java", 20L, 1, 3);

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), gone, Map.of(LEXICAL, 2), a), details(a), Map.of(), NO_SIGNALS, 12, 10_000);

        // Then
        assertThat(packed.evidence())
                .extracting(Evidence::evidenceId, Evidence::path)
                .containsExactly(org.assertj.core.groups.Tuple.tuple("E1", "A.java"));
    }

    @Test
    void failsWhenAMergeNeedsAFileThatWasNotLoaded() {
        // Given
        ChunkDetail first = chunk(1, "A.java", 10L, 1, 12);
        ChunkDetail second = chunk(2, "A.java", 10L, 10, 20);

        // When / Then
        assertThatIllegalStateException()
                .isThrownBy(() -> EvidencePacker.pack(
                        fused(Map.of(LEXICAL, 1), first, Map.of(LEXICAL, 2), second),
                        details(first, second),
                        Map.of(),
                        NO_SIGNALS,
                        12,
                        10_000));
    }

    @Test
    void packsExpansionsRightAfterTheirSeedWithAViaLabel() {
        // Given: seed a, then b; a has a caller c and a callee d
        ChunkDetail a = chunk(1, "A.java", 10L, 1, 3);
        ChunkDetail b = chunk(2, "B.java", 20L, 1, 3);
        ChunkDetail c = chunk(3, "C.java", 30L, 1, 3);
        ChunkDetail d = chunk(4, "D.java", 40L, 1, 3);

        // When
        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), a, Map.of(LEXICAL, 2), b),
                details(a, b),
                Map.of(),
                NO_SIGNALS,
                List.of(new Expansion(1, c, Via.Relation.CALLS), new Expansion(1, d, Via.Relation.CALLED_BY)),
                12,
                10_000);

        // Then
        assertThat(packed.evidence())
                .extracting(
                        Evidence::evidenceId,
                        Evidence::path,
                        item -> item.via() == null ? "" : item.via().label())
                .containsExactly(
                        tuple("E1", "A.java", ""),
                        tuple("E2", "C.java", "CALLS E1"),
                        tuple("E3", "D.java", "CALLED_BY E1"),
                        tuple("E4", "B.java", ""));
        assertThat(packed.evidence().get(1).ranks()).isEmpty();
        assertThat(packed.evidence().get(1).fusedScore()).isZero();
    }

    @Test
    void expansionsCountAgainstFinalKAndDisplaceLaterFusedItems() {
        ChunkDetail a = chunk(1, "A.java", 10L, 1, 3);
        ChunkDetail b = chunk(2, "B.java", 20L, 1, 3);
        ChunkDetail c = chunk(3, "C.java", 30L, 1, 3);

        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), a, Map.of(LEXICAL, 2), b),
                details(a, b),
                Map.of(),
                NO_SIGNALS,
                List.of(new Expansion(1, c, Via.Relation.CALLS)),
                2,
                10_000);

        assertThat(packed.evidence()).extracting(Evidence::path).containsExactly("A.java", "C.java");
    }

    @Test
    void dropsExpansionsOfAnUnpackedSeedAndOnesAlreadyCovered() {
        // Given: seed big is over the budget, so its expansion c is dropped; b's expansion overlaps b
        ChunkDetail big = chunk(1, "A.java", 10L, 1, 30);
        ChunkDetail b = chunk(2, "B.java", 20L, 1, 3);
        ChunkDetail bAgain = chunk(5, "B.java", 20L, 2, 3);
        ChunkDetail c = chunk(3, "C.java", 30L, 1, 3);
        int budget = EvidencePacker.estimate(b.header(), b.content()) * 2;

        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), big, Map.of(LEXICAL, 2), b),
                details(big, b),
                Map.of(),
                NO_SIGNALS,
                List.of(new Expansion(1, c, Via.Relation.CALLS), new Expansion(2, bAgain, Via.Relation.CALLS)),
                12,
                budget);

        assertThat(packed.evidence()).extracting(Evidence::path).containsExactly("B.java");
    }

    @Test
    void aLaterFusedChunkOfAnExpandedSymbolMergesIntoTheExpansionItem() {
        // Given: c is added as a's caller, then ranked by the fused list too
        ChunkDetail a = chunk(1, "A.java", 10L, 1, 3);
        ChunkDetail c = chunk(3, "A.java", 30L, 10, 12);
        ChunkDetail cLater = chunk(4, "A.java", 30L, 12, 14);

        Packed packed = EvidencePacker.pack(
                fused(Map.of(LEXICAL, 1), a, Map.of(VECTOR, 1), cLater),
                details(a, cLater),
                Map.of("A.java", FILE),
                NO_SIGNALS,
                List.of(new Expansion(1, c, Via.Relation.CALLS)),
                12,
                10_000);

        assertThat(packed.evidence()).hasSize(2);
        Evidence merged = packed.evidence().get(1);
        assertThat(merged.startLine()).isEqualTo(10);
        assertThat(merged.endLine()).isEqualTo(14);
        assertThat(merged.ranks()).containsExactly(entry(VECTOR, 1));
        assertThat(merged.via()).isEqualTo(new Via(Via.Relation.CALLS, "E1"));
    }

    @Test
    void returnsNothingForNothing() {
        assertThat(EvidencePacker.pack(List.of(), Map.of(), Map.of(), NO_SIGNALS, 12, 10_000)
                        .evidence())
                .isEmpty();
    }

    /** A chunk of {@link #FILE}'s lines {@code start..end}; its header is its path. */
    private static ChunkDetail chunk(long id, String path, @Nullable Long symbolId, int start, int end) {
        return new ChunkDetail(
                id, path, symbolId, symbolId == null ? null : "key-" + symbolId, start, end, path, lines(start, end));
    }

    private static String lines(int start, int end) {
        return IntStream.rangeClosed(start, end).mapToObj(i -> "line " + i).collect(Collectors.joining("\n"));
    }

    /** Fused candidates in the order given: alternating ranks and chunks, with a descending score. */
    private static List<Fused> fused(Object... ranksAndChunks) {
        return IntStream.range(0, ranksAndChunks.length / 2)
                .mapToObj(i -> {
                    @SuppressWarnings("unchecked")
                    Map<RetrieverName, Integer> ranks = (Map<RetrieverName, Integer>) ranksAndChunks[2 * i];
                    ChunkDetail chunk = (ChunkDetail) ranksAndChunks[2 * i + 1];
                    return new Fused(chunk.chunkId(), 1.0 / (i + 1), ranks);
                })
                .toList();
    }

    private static Map<Long, ChunkDetail> details(ChunkDetail... chunks) {
        return Stream.of(chunks).collect(Collectors.toMap(ChunkDetail::chunkId, Function.identity()));
    }
}
