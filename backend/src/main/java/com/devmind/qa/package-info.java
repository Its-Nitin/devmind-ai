/**
 * Q&amp;A module: answers a question about one indexed revision with server-validated citations (architecture §6,
 * ADR-0008), and keeps the conversations.
 *
 * <p>Public API: the outcome types {@link com.devmind.qa.QaOutcome}, {@link com.devmind.qa.CitedEvidence} and
 * {@link com.devmind.qa.ValidatedClaim}. No other module calls Q&amp;A yet; the QA evaluation (M4 step 8) will add the
 * API it needs.
 */
@NullMarked
package com.devmind.qa;

import org.jspecify.annotations.NullMarked;
