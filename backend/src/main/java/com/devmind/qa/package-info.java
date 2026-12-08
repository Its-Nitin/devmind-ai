/**
 * Q&amp;A module: answers a question about one indexed revision with server-validated citations (architecture §6,
 * ADR-0008), and keeps the conversations.
 *
 * <p>Public API: the outcome types {@link com.devmind.qa.QaOutcome}, {@link com.devmind.qa.CitedEvidence} and
 * {@link com.devmind.qa.ValidatedClaim}, and {@link com.devmind.qa.QaApi} with {@link com.devmind.qa.QaTrace}, which
 * only the evaluation runner calls (M4 step 8): an answer without the conversation, with every step reported.
 */
@NullMarked
package com.devmind.qa;

import org.jspecify.annotations.NullMarked;
