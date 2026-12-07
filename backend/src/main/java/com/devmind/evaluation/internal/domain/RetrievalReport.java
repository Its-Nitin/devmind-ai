package com.devmind.evaluation.internal.domain;

import com.devmind.ai.EmbeddingModelRef;
import com.devmind.evaluation.internal.domain.QuestionScorer.Score;
import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrievalConfig;
import com.devmind.retrieval.RetrievalDiagnostics.LexicalMode;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.RetrieverRun;
import java.time.Instant;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A retrieval evaluation report (M3 step 5, ADR-0011): everything needed to reproduce the run, the metrics, and each
 * question's result. Written as JSON and Markdown under {@code evaluation/reports}.
 */
public record RetrievalReport(Header header, RetrievalMetrics.Summary summary, List<QuestionReport> questions) {

    public RetrievalReport {
        Objects.requireNonNull(header, "header");
        Objects.requireNonNull(summary, "summary");
        questions = List.copyOf(questions);
    }

    /** An unmodifiable copy in {@link RetrieverName} order, so reports list ranks the same way on every run. */
    static Map<RetrieverName, Integer> inRetrieverOrder(Map<RetrieverName, Integer> ranks) {
        return ranks.isEmpty() ? Map.of() : Collections.unmodifiableMap(new EnumMap<>(ranks));
    }

    /**
     * What the run was: enough to reproduce it.
     *
     * @param devmindCommit HEAD of the DevMind checkout the runner ran from; {@code unknown} outside a Git checkout
     * @param devmindDirty whether that checkout had uncommitted changes, so HEAD alone doesn't reproduce it
     * @param dataset the dataset file as given to the runner
     * @param datasetSha256 SHA-256 of the dataset file's bytes
     * @param split {@code DEV}, {@code HOLDOUT} or {@code ALL}
     * @param revisions every commit asked at, with the index config it was indexed under
     * @param embeddingModel the model behind the vectors, with its digest
     * @param retrievalConfig every retrieval parameter (AI-10)
     * @param complete false if any retriever failed or timed out on any question, so the numbers understate the config
     */
    public record Header(
            String devmindCommit,
            boolean devmindDirty,
            Instant createdAt,
            String mode,
            String configName,
            String dataset,
            int datasetVersion,
            String datasetSha256,
            String split,
            String target,
            List<RevisionRef> revisions,
            EmbeddingModelRef embeddingModel,
            RetrievalConfig retrievalConfig,
            boolean complete) {

        public Header {
            revisions = List.copyOf(revisions);
        }
    }

    /** A commit the run asked at, and the index config it was indexed under. */
    public record RevisionRef(String commitSha, String indexConfigHash) {}

    /**
     * One question's result.
     *
     * @param revision the commit it was asked at
     * @param pass whether an expected item is in the top 10; always false for a question that must abstain, which
     *     isn't scored here (M4 scores abstention)
     * @param top the first 10 candidates of the fused ranking
     * @param runs how each retriever did, with each one's rank-1 score
     * @param signals the packed evidence's absolute signals, which the Q&A abstention gate reads (M4 step 5)
     * @param latencyMillis the whole retrieval
     */
    public record QuestionReport(
            String id,
            String category,
            String split,
            String revision,
            String question,
            boolean mustAbstain,
            boolean pass,
            Score score,
            List<CandidateReport> top,
            @Nullable LexicalMode lexicalMode,
            List<RetrieverRun> runs,
            EvidenceSignals signals,
            long latencyMillis) {

        public QuestionReport {
            Objects.requireNonNull(signals, "signals");
            top = List.copyOf(top);
            runs = List.copyOf(runs);
        }

        /** Whether every retriever finished. */
        public boolean complete() {
            return runs.stream().allMatch(run -> run.status() == RetrieverRun.Status.OK);
        }
    }

    /**
     * Absolute signals of the packed evidence, for calibrating the abstention gate on the dev split (M4 step 5).
     *
     * @param bestVectorSimilarity the best cosine similarity among the items; null if the vector retriever returned none
     * @param exactSymbolHit whether any item's symbol matched a name in the question exactly
     */
    public record EvidenceSignals(@Nullable Double bestVectorSimilarity, boolean exactSymbolHit) {

        /** The signals of {@code evidence}. */
        public static EvidenceSignals of(List<Evidence> evidence) {
            Double best = null;
            boolean exact = false;
            for (Evidence item : evidence) {
                Double similarity = item.bestVectorSimilarity();
                if (similarity != null && (best == null || similarity > best)) {
                    best = similarity;
                }
                exact |= item.exactSymbolHit();
            }
            return new EvidenceSignals(best, exact);
        }
    }

    /**
     * One candidate of the fused ranking.
     *
     * @param symbol its symbol key; null for text
     * @param ranks each retriever's rank for it
     * @param expected whether it matches an expected item
     */
    public record CandidateReport(
            int rank,
            String path,
            @Nullable String symbol,
            int startLine,
            int endLine,
            double fusedScore,
            Map<RetrieverName, Integer> ranks,
            boolean expected) {

        public CandidateReport {
            ranks = inRetrieverOrder(ranks);
        }
    }
}
