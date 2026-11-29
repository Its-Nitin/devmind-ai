package com.devmind.retrieval.internal.domain;

import static com.devmind.retrieval.RetrieverName.LEXICAL;
import static com.devmind.retrieval.RetrieverName.SYMBOL;
import static com.devmind.retrieval.RetrieverName.VECTOR;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.entry;
import static org.assertj.core.api.Assertions.within;

import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.domain.RrfFusion.Fused;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RrfFusionTest {

    @Test
    void sumsReciprocalRanksAcrossRetrievers() {
        // Given: chunk 1 is 1st lexically and 3rd by vector; chunk 2 is 2nd lexically only
        Map<RetrieverName, List<RankedChunk>> lists = Map.of(
                LEXICAL, ranked(1, 2),
                VECTOR, ranked(7, 8, 1));

        // When
        List<Fused> fused = RrfFusion.fuse(lists, 60);

        // Then
        Fused first = fused.getFirst();
        assertThat(first.chunkId()).isEqualTo(1);
        assertThat(first.score()).isCloseTo(1.0 / 61 + 1.0 / 63, within(1e-12));
        assertThat(first.ranks()).containsExactly(entry(LEXICAL, 1), entry(VECTOR, 3));
        assertThat(fused).extracting(Fused::chunkId).containsExactly(1L, 7L, 2L, 8L);
    }

    @Test
    void breaksScoreTiesByBestSingleRankThenByChunkId() {
        // Given: with k = 1 the scores are exact binary fractions. 10, 12 and 13 all score 1/2: 10 and 13 from one
        // first place each, 12 from two third places. 11 and 14 both score 1/3 from a second place.
        Map<RetrieverName, List<RankedChunk>> lists = Map.of(LEXICAL, ranked(10, 11, 12), VECTOR, ranked(13, 14, 12));

        // When
        List<Fused> fused = RrfFusion.fuse(lists, 1);

        // Then
        assertThat(fused).extracting(Fused::score).containsExactly(0.5, 0.5, 0.5, 1.0 / 3, 1.0 / 3);
        assertThat(fused).extracting(Fused::chunkId).containsExactly(10L, 13L, 12L, 11L, 14L);
    }

    @Test
    void givesTheSameOrderWhateverOrderTheListsArrive() {
        // Given
        Map<RetrieverName, List<RankedChunk>> forward = new LinkedHashMap<>();
        forward.put(LEXICAL, ranked(1, 2, 3));
        forward.put(VECTOR, ranked(3, 2, 1));
        forward.put(SYMBOL, ranked(2));
        Map<RetrieverName, List<RankedChunk>> backward = new LinkedHashMap<>();
        backward.put(SYMBOL, ranked(2));
        backward.put(VECTOR, ranked(3, 2, 1));
        backward.put(LEXICAL, ranked(1, 2, 3));

        // When / Then
        assertThat(RrfFusion.fuse(backward, 60)).isEqualTo(RrfFusion.fuse(forward, 60));
    }

    @Test
    void countsAChunkListedTwiceByOneRetrieverOnceAtItsBetterRank() {
        // When
        List<Fused> fused =
                RrfFusion.fuse(Map.of(LEXICAL, List.of(new RankedChunk(1, 4, 0), new RankedChunk(1, 2, 0))), 60);

        // Then
        assertThat(fused).singleElement().satisfies(chunk -> {
            assertThat(chunk.ranks()).containsEntry(LEXICAL, 2);
            assertThat(chunk.score()).isCloseTo(1.0 / 62, within(1e-12));
        });
    }

    @Test
    void returnsNothingWithoutResults() {
        assertThat(RrfFusion.fuse(Map.of(), 60)).isEmpty();
        assertThat(RrfFusion.fuse(Map.of(LEXICAL, List.of()), 60)).isEmpty();
    }

    @Test
    void rejectsANonPositiveK() {
        assertThatIllegalArgumentException().isThrownBy(() -> RrfFusion.fuse(Map.of(), 0));
    }

    private static List<RankedChunk> ranked(long... chunkIds) {
        return IntStream.range(0, chunkIds.length)
                .mapToObj(i -> new RankedChunk(chunkIds[i], i + 1, 0))
                .toList();
    }
}
