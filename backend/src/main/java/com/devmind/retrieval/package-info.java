/**
 * Retrieval module: finds the evidence for a question in one indexed revision (ADR-0007). Three retrievers (lexical,
 * vector, symbol) are fused with RRF and packed into a context budget (architecture §7).
 *
 * <p>Public API: {@link com.devmind.retrieval.RetrievalApi}, {@link com.devmind.retrieval.RetrievalConfig} and the
 * result types. Graph expansion arrives with the edges in M5.
 */
@NullMarked
package com.devmind.retrieval;

import org.jspecify.annotations.NullMarked;
