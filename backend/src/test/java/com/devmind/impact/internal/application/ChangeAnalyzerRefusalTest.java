package com.devmind.impact.internal.application;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.devmind.indexing.IndexingApi;
import com.devmind.indexing.RevisionSnapshotApi;
import com.devmind.indexing.SymbolGraphApi;
import com.devmind.shared.ConflictException;
import java.time.Duration;
import org.junit.jupiter.api.Test;

/** M5 step 5: a revision that isn't READY is refused before anything is read or diffed. */
class ChangeAnalyzerRefusalTest {

    private final IndexingApi indexing = mock(IndexingApi.class);
    private final RevisionSnapshotApi snapshots = mock(RevisionSnapshotApi.class);
    private final SymbolGraphApi graph = mock(SymbolGraphApi.class);
    private final RiskAnalyst risks = mock(RiskAnalyst.class);
    private final ChangeAnalyzer analyzer = new ChangeAnalyzer(
            indexing,
            snapshots,
            new ImpactGraph(graph),
            risks,
            new ImpactProperties(
                    3, 200, 500, 5, 50, 150, new ImpactProperties.Risk(2048, 0, Duration.ofMinutes(1), 4500, 3, 80)));

    @Test
    void refusesBeforeAnyDiffWhenHeadIsNotReady() {
        // Given
        when(indexing.readyRevision(anyLong(), eq("head")))
                .thenThrow(new ConflictException("revision-not-ready", "not ready"));

        // When / Then
        assertThatThrownBy(() -> analyzer.analyze(1L, "base", "head"))
                .isInstanceOf(ConflictException.class)
                .hasFieldOrPropertyWithValue("code", "revision-not-ready");
        verifyNoInteractions(snapshots, graph, risks);
    }
}
