/**
 * Evaluation module: benchmark datasets, runners, metrics and reports (ADR-0011). Everything in it is active only in
 * the {@code eval} profile, and its runs are never part of {@code mvn verify} (TEST-11).
 *
 * <p>No public API: nothing else calls it. M3 evaluates retrieval; Q&amp;A (M4) and impact (M5) runs follow.
 */
@NullMarked
package com.devmind.evaluation;

import org.jspecify.annotations.NullMarked;
