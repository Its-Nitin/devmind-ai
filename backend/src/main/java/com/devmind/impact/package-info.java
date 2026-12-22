/**
 * Impact module: from a base…head pair of indexed revisions, the changed symbols, what depends on them, the tests to
 * run and the findings about the change (M5, architecture §9).
 *
 * <p>No public API yet: {@code ImpactApi}, the analysis job and its endpoints come with M5 step 9 (owner decision
 * 2026-12-20). Reads the index through {@link com.devmind.indexing.IndexingApi}, {@link
 * com.devmind.indexing.RevisionSnapshotApi} and {@link com.devmind.indexing.SymbolGraphApi}, and asks the model for
 * INFERRED findings through {@link com.devmind.ai.ChatModelPort} (step 8).
 */
@NullMarked
package com.devmind.impact;

import org.jspecify.annotations.NullMarked;
