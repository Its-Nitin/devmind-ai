package com.devmind.indexing;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;

/**
 * Bulk reads of one indexed revision, for comparing two revisions in impact analysis (M5 step 5, owner decision
 * 2026-12-20). Every read is scoped to the revision given (DB-7). Doesn't check access: the caller has authorized the
 * project with {@code ProjectAccessPolicy} (SEC-1) and resolved the revision with {@link IndexingApi#readyRevision}.
 * The IDs are internal and never leave the server (API-5).
 */
public interface RevisionSnapshotApi {

    /**
     * Returns the revision's files.
     *
     * @param revisionId internal revision ID, from {@link IndexedRevision#revisionId()}
     * @return every indexed path with its blob, by path in byte order; empty for an unknown revision
     */
    List<RevisionFile> files(long revisionId);

    /**
     * Returns a file's stored content: LF-normalized and redacted, so line numbers match the symbols' ranges.
     *
     * @return empty if the revision has no file at {@code path}
     */
    Optional<String> content(long revisionId, String path);

    /**
     * Returns every symbol of the revision. A blob at several paths lists its symbols once, at the first path.
     *
     * @return by path in byte order, then start line; empty for an unknown revision
     */
    List<RevisionSymbol> symbols(long revisionId);

    /**
     * Returns the revision's edges that have no target symbol: calls and type uses that point outside the revision or
     * couldn't be resolved (ADR-0004).
     *
     * @return by source symbol, then line
     */
    List<UnresolvedEdge> unresolvedEdges(long revisionId);

    /**
     * Returns how many entries indexing left out of the revision, for each reason that left any out ({@code path},
     * {@code size}, ...). Those files can't be compared between revisions.
     *
     * @return empty if the revision is unknown or wrote no stats
     */
    Map<String, Integer> exclusions(long revisionId);

    /**
     * A file of a revision.
     *
     * @param path repository-relative, {@code /}-separated
     * @param blobId internal {@code file_blob} ID; two revisions with the same blob at a path have the same content
     */
    record RevisionFile(String path, long blobId) {

        public RevisionFile {
            Objects.requireNonNull(path, "path");
        }
    }

    /**
     * A symbol of a revision. The fields mean what they mean in {@link ParsedSymbol}.
     *
     * @param id internal {@code code_symbol} ID, for {@link SymbolGraphApi}
     * @param parentId the enclosing type's ID; null for a top-level type
     * @param path the file it's declared in
     */
    record RevisionSymbol(
            long id,
            @Nullable Long parentId,
            String path,
            SymbolKind kind,
            String name,
            String qualifiedName,
            @Nullable String signature,
            String symbolKey,
            List<String> modifiers,
            List<String> annotations,
            boolean test,
            int startLine,
            int endLine) {

        public RevisionSymbol {
            Objects.requireNonNull(path, "path");
            Objects.requireNonNull(kind, "kind");
            Objects.requireNonNull(symbolKey, "symbolKey");
            modifiers = List.copyOf(modifiers);
            annotations = List.copyOf(annotations);
        }

        /** Returns whether {@code line} (1-based) is within the symbol's range. */
        public boolean contains(int line) {
            return startLine <= line && line <= endLine;
        }
    }

    /**
     * An edge without a target symbol.
     *
     * @param sourceSymbolId internal ID of the symbol it starts at
     * @param targetRef the target as text: a qualified signature or type name for an external target, {@code
     *     name/argc} for an unresolved call (optionally after {@code Type.}), the written name for an unresolved type
     * @param line where the source uses the target, 1-based
     */
    record UnresolvedEdge(long sourceSymbolId, EdgeRelation relation, String targetRef, int line) {

        public UnresolvedEdge {
            Objects.requireNonNull(relation, "relation");
            Objects.requireNonNull(targetRef, "targetRef");
        }
    }
}
