/**
 * Indexing module: revisions, blobs, symbols, chunks and their embeddings (M2, M3).
 *
 * <p>Public API: the {@link com.devmind.indexing.CodeParser} SPI and its result types, {@link
 * com.devmind.indexing.RevisionReadyEvent}, and {@link com.devmind.indexing.IndexingApi} with {@link
 * com.devmind.indexing.IndexedRevision} for the modules that read the index (retrieval, evaluation), and {@link
 * com.devmind.indexing.SymbolGraphApi} with the edge enums for walks over the symbol graph (M5), and {@link
 * com.devmind.indexing.RevisionSnapshotApi} for whole-revision reads in impact analysis (M5 step 5).
 */
@NullMarked
package com.devmind.indexing;

import org.jspecify.annotations.NullMarked;
