/**
 * Retrieval module: finds the evidence for a question in one indexed revision (ADR-0007). Three retrievers (lexical,
 * vector, symbol) are fused with RRF and packed into a context budget (architecture §7).
 *
 * <p>Public API: {@link com.devmind.retrieval.RetrievalApi}, {@link com.devmind.retrieval.RetrievalConfig} and the
 * result types. Graph expansion (M5 step 4) adds callers and callees of the top method seeds, labelled with a {@link
 * com.devmind.retrieval.Via}; it is off unless {@code devmind.retrieval.graph-expansion.enabled} is set.
 */
@NullMarked
package com.devmind.retrieval;

import org.jspecify.annotations.NullMarked;
