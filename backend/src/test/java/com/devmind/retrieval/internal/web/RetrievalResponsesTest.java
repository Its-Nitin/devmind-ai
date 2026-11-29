package com.devmind.retrieval.internal.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.web.RetrievalResponses.EvidenceResponse;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class RetrievalResponsesTest {

    @Test
    void cutsLongContentToFortyLinesAndSaysSo() {
        // Given
        String content = IntStream.rangeClosed(1, 41).mapToObj(i -> "line " + i).collect(Collectors.joining("\n"));

        // When
        EvidenceResponse response = EvidenceResponse.of(evidence(content));

        // Then
        assertThat(response.contentTruncated()).isTrue();
        assertThat(response.content()).endsWith("line 40").doesNotContain("line 41");
    }

    @Test
    void keepsContentOfFortyLines() {
        // Given
        String content = IntStream.rangeClosed(1, 40).mapToObj(i -> "line " + i).collect(Collectors.joining("\n"));

        // When
        EvidenceResponse response = EvidenceResponse.of(evidence(content));

        // Then
        assertThat(response.contentTruncated()).isFalse();
        assertThat(response.content()).isEqualTo(content);
    }

    private static Evidence evidence(String content) {
        return new Evidence(
                "E1",
                List.of(1L),
                "A.java",
                null,
                1,
                41,
                "A.java",
                content,
                0.1,
                Map.of(RetrieverName.LEXICAL, 1),
                null,
                false);
    }
}
