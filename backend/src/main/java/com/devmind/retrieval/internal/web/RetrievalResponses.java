package com.devmind.retrieval.internal.web;

import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrievalDiagnostics;
import com.devmind.retrieval.RetrievalDiagnostics.LexicalMode;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.RetrieverRun;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;

/** Response bodies of {@link RetrievalController} (API-1). Internal chunk IDs are left out (API-5). */
final class RetrievalResponses {

    /** Lines of content per evidence item at most; the debug view is for ranking, not for reading whole files. */
    static final int MAX_CONTENT_LINES = 40;

    private static final Pattern LINE_BREAK = Pattern.compile("\n");

    private RetrievalResponses() {}

    /**
     * The evidence for a question, best first.
     *
     * @param commitSha the full SHA of the revision searched (API-7)
     */
    record RetrieveResponse(String commitSha, List<EvidenceResponse> evidence, DiagnosticsResponse diagnostics) {

        static RetrieveResponse of(RetrievalResult result) {
            return new RetrieveResponse(
                    result.commitSha(),
                    result.evidence().stream().map(EvidenceResponse::of).toList(),
                    DiagnosticsResponse.of(
                            result.diagnostics(), result.candidates().size()));
        }
    }

    /**
     * One evidence item.
     *
     * @param symbol the symbol key of its first chunk; null for text
     * @param content at most {@value RetrievalResponses#MAX_CONTENT_LINES} lines
     * @param contentTruncated whether {@code content} was cut to that many lines
     * @param ranks the best rank each retriever gave its chunks, by retriever
     * @param bestVectorSimilarity the best cosine similarity of its chunks, if the vector retriever returned one
     * @param via why graph expansion added it, e.g. {@code CALLED_BY E2}; null for an item from the fused ranking
     */
    record EvidenceResponse(
            String evidenceId,
            String path,
            @Nullable String symbol,
            int startLine,
            int endLine,
            String header,
            String content,
            boolean contentTruncated,
            double fusedScore,
            Map<RetrieverName, Integer> ranks,
            @Nullable Double bestVectorSimilarity,
            boolean exactSymbolHit,
            @Nullable String via) {

        static EvidenceResponse of(Evidence evidence) {
            String[] lines = LINE_BREAK.split(evidence.content(), -1);
            boolean truncated = lines.length > MAX_CONTENT_LINES;
            return new EvidenceResponse(
                    evidence.evidenceId(),
                    evidence.path(),
                    evidence.symbol(),
                    evidence.startLine(),
                    evidence.endLine(),
                    evidence.header(),
                    truncated ? String.join("\n", List.of(lines).subList(0, MAX_CONTENT_LINES)) : evidence.content(),
                    truncated,
                    evidence.fusedScore(),
                    evidence.ranks(),
                    evidence.bestVectorSimilarity(),
                    evidence.exactSymbolHit(),
                    evidence.via() == null ? null : evidence.via().label());
        }
    }

    /**
     * What the retrieval did.
     *
     * @param lexicalMode the full-text query form that ran; null if the lexical retriever didn't run or failed
     * @param candidates chunks in the fused ranking the evidence was packed from
     */
    record DiagnosticsResponse(
            List<String> identifierTokens,
            @Nullable LexicalMode lexicalMode,
            List<RetrieverRunResponse> retrievers,
            int candidates,
            int packedTokens,
            long totalMillis) {

        static DiagnosticsResponse of(RetrievalDiagnostics diagnostics, int candidates) {
            return new DiagnosticsResponse(
                    diagnostics.identifierTokens(),
                    diagnostics.lexicalMode(),
                    diagnostics.runs().stream().map(RetrieverRunResponse::of).toList(),
                    candidates,
                    diagnostics.packedTokens(),
                    diagnostics.totalMillis());
        }
    }

    /**
     * One retriever's run.
     *
     * @param errorCode why it failed; null unless the status is {@code FAILED}
     */
    record RetrieverRunResponse(
            RetrieverName retriever,
            RetrieverRun.Status status,
            int hits,
            long millis,
            @Nullable String errorCode) {

        static RetrieverRunResponse of(RetrieverRun run) {
            return new RetrieverRunResponse(run.retriever(), run.status(), run.hits(), run.millis(), run.errorCode());
        }
    }
}
