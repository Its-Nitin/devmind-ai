/**
 * Impact module: from a base…head pair of indexed revisions, the changed symbols, what depends on them, the tests to
 * run and the findings about the change (M5, architecture §9).
 *
 * <p>Public API: {@link com.devmind.impact.ImpactApi}, which starts an analysis as an {@code ANALYSIS} job and reads
 * its status (M5 step 9; reading the report from another module comes with step 12). The analysis reads the index
 * through {@link com.devmind.indexing.IndexingApi}, {@link com.devmind.indexing.RevisionSnapshotApi} and {@link
 * com.devmind.indexing.SymbolGraphApi}, and asks the model for INFERRED findings through {@link
 * com.devmind.ai.ChatModelPort} (step 8).
 */
@NullMarked
package com.devmind.impact;

import org.jspecify.annotations.NullMarked;
