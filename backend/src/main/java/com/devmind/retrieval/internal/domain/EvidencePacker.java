package com.devmind.retrieval.internal.domain;

import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrieverName;
import com.devmind.retrieval.internal.domain.RrfFusion.Fused;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;

/**
 * Packs the fused ranking into evidence (M3 step 4, architecture §7.4): walks it best first, merges a chunk into an
 * already packed item of the same file and symbol when their lines overlap, skips a chunk that would overrun the token
 * budget, and stops at {@code finalK} items. IDs {@code E1..En} follow the packed order.
 *
 * <p>A merged item is re-sliced from the file, so its content is the real source of the union of lines, never two
 * chunks pasted together; that also replaces a type header chunk's elided bodies.
 */
public final class EvidencePacker {

    private static final Pattern LINE_BREAK = Pattern.compile("\n");

    private EvidencePacker() {}

    /**
     * What the retrievers said about the chunks, beyond their ranks.
     *
     * @param vectorSimilarity cosine similarity of each chunk the vector retriever returned
     * @param exactSymbolChunks chunks the symbol retriever matched by exact name
     */
    public record Signals(Map<Long, Double> vectorSimilarity, Set<Long> exactSymbolChunks) {

        public Signals {
            vectorSimilarity = Map.copyOf(vectorSimilarity);
            exactSymbolChunks = Set.copyOf(exactSymbolChunks);
        }
    }

    /** The packed evidence and its estimated size. */
    public record Packed(List<Evidence> evidence, int tokens) {

        public Packed {
            evidence = List.copyOf(evidence);
        }
    }

    /**
     * Packs {@code fused}.
     *
     * @param details the fused chunks; a chunk missing here is skipped
     * @param fileContents the content of every file that has two mergeable chunks in {@code details}
     * @param finalK items packed at most, positive
     * @param budgetTokens estimated tokens packed at most, header and content (4 characters per token)
     * @throws IllegalStateException if a merge needs a file that {@code fileContents} lacks, or lines it doesn't have
     */
    public static Packed pack(
            List<Fused> fused,
            Map<Long, ChunkDetail> details,
            Map<String, String> fileContents,
            Signals signals,
            int finalK,
            int budgetTokens) {
        List<Item> items = new ArrayList<>();
        int tokens = 0;
        for (Fused candidate : fused) {
            ChunkDetail chunk = details.get(candidate.chunkId());
            if (chunk == null) {
                continue;
            }
            Item target = items.stream()
                    .filter(item -> item.first.mergeableWith(chunk) && item.overlaps(chunk))
                    .findFirst()
                    .orElse(null);
            if (target != null) {
                int start = Math.min(target.startLine, chunk.startLine());
                int end = Math.max(target.endLine, chunk.endLine());
                String content = slice(fileContents, chunk.path(), start, end);
                int grown = estimate(target.first.header(), content) - target.tokens;
                if (tokens + grown <= budgetTokens) {
                    target.merge(chunk, candidate, signals, start, end, content);
                    tokens += grown;
                }
                continue;
            }
            if (items.size() == finalK) {
                break;
            }
            int size = estimate(chunk.header(), chunk.content());
            if (tokens + size <= budgetTokens) {
                items.add(new Item(chunk, candidate, signals, size));
                tokens += size;
            }
        }
        List<Evidence> evidence = IntStream.range(0, items.size())
                .mapToObj(i -> items.get(i).toEvidence("E" + (i + 1)))
                .toList();
        return new Packed(evidence, tokens);
    }

    /** Estimated tokens of an item: header and content at 4 characters per token, rounded up. */
    static int estimate(String header, String content) {
        return (header.length() + content.length() + 3) / 4;
    }

    private static String slice(Map<String, String> fileContents, String path, int start, int end) {
        String file = fileContents.get(path);
        if (file == null) {
            throw new IllegalStateException("no content loaded for a file that needs merging");
        }
        String[] lines = LINE_BREAK.split(file, -1);
        if (start < 1 || end > lines.length) {
            throw new IllegalStateException("lines " + start + "-" + end + " are outside the file");
        }
        return String.join("\n", List.of(lines).subList(start - 1, end));
    }

    /** One evidence item being packed. */
    private static final class Item {

        private final ChunkDetail first;
        private final double fusedScore;
        private final List<Long> chunkIds = new ArrayList<>();
        private final EnumMap<RetrieverName, Integer> ranks = new EnumMap<>(RetrieverName.class);
        private @Nullable Double bestVectorSimilarity;
        private boolean exactSymbolHit;
        private int startLine;
        private int endLine;
        private String content;
        private int tokens;

        Item(ChunkDetail chunk, Fused fused, Signals signals, int tokens) {
            this.first = chunk;
            this.fusedScore = fused.score();
            this.startLine = chunk.startLine();
            this.endLine = chunk.endLine();
            this.content = chunk.content();
            this.tokens = tokens;
            absorb(chunk, fused, signals);
        }

        boolean overlaps(ChunkDetail chunk) {
            return chunk.startLine() <= endLine && chunk.endLine() >= startLine;
        }

        void merge(ChunkDetail chunk, Fused fused, Signals signals, int start, int end, String merged) {
            startLine = start;
            endLine = end;
            content = merged;
            tokens = estimate(first.header(), merged);
            absorb(chunk, fused, signals);
        }

        private void absorb(ChunkDetail chunk, Fused fused, Signals signals) {
            chunkIds.add(chunk.chunkId());
            fused.ranks().forEach((retriever, rank) -> ranks.merge(retriever, rank, Math::min));
            Double similarity = signals.vectorSimilarity().get(chunk.chunkId());
            if (similarity != null && (bestVectorSimilarity == null || similarity > bestVectorSimilarity)) {
                bestVectorSimilarity = similarity;
            }
            exactSymbolHit |= signals.exactSymbolChunks().contains(chunk.chunkId());
        }

        Evidence toEvidence(String evidenceId) {
            return new Evidence(
                    evidenceId,
                    chunkIds,
                    first.path(),
                    first.symbolKey(),
                    startLine,
                    endLine,
                    first.header(),
                    content,
                    fusedScore,
                    ranks,
                    bestVectorSimilarity,
                    exactSymbolHit);
        }
    }
}
