package com.devmind.ai;

import java.time.Duration;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * What one logical chat call produced. {@code value} is set exactly when the outcome is {@link Outcome#OK} or {@link
 * Outcome#REPAIRED}; otherwise the caller degrades (AI-4). Never contains the raw model output (OBS-3, AI-13).
 *
 * @param value the parsed answer
 * @param outcome how the call ended
 * @param validationErrors why the output was rejected, without its content; empty unless the output was invalid
 * @param usage tokens across all attempts of this logical call
 * @param latency wall time across all attempts
 * @param model the model that answered, or the configured one when none did
 * @param callId the internal ID of the call's {@code llm_call} audit row, for linking records to it; set by the port,
 *     null before the call is audited, and for a cached result, which made no call. Never sent to clients (API-5)
 * @param cached whether the result was replayed from the evaluation response cache instead of calling the model
 *     (ADR-0006, {@code eval} profile only); usage and latency are then the original call's
 * @param <T> the output record type
 */
public record StructuredResult<T>(
        @Nullable T value,
        Outcome outcome,
        List<String> validationErrors,
        Usage usage,
        Duration latency,
        String model,
        @Nullable Long callId,
        boolean cached) {

    /** How a logical call ended; stored in {@code llm_call.outcome}. */
    public enum Outcome {
        /** Valid output on the first try. */
        OK,
        /** Valid output after the one repair call (AI-4). */
        REPAIRED,
        /** The output never parsed or validated. */
        INVALID_OUTPUT,
        /** The model didn't answer in time. */
        TIMEOUT,
        /** The model server failed or couldn't be reached. */
        ERROR;

        /** Whether this outcome carries a value. */
        public boolean succeeded() {
            return this == OK || this == REPAIRED;
        }
    }

    public StructuredResult {
        validationErrors = List.copyOf(validationErrors);
        if ((value != null) != outcome.succeeded()) {
            throw new IllegalArgumentException("a value is present exactly when the outcome is OK or REPAIRED");
        }
    }

    /** A call that produced no value. */
    public static <T> StructuredResult<T> failed(
            Outcome outcome, List<String> validationErrors, Usage usage, Duration latency, String model) {
        return new StructuredResult<>(null, outcome, validationErrors, usage, latency, model, null, false);
    }

    /** This result, linked to its {@code llm_call} audit row. */
    public StructuredResult<T> withCallId(long auditRowId) {
        return new StructuredResult<>(value, outcome, validationErrors, usage, latency, model, auditRowId, cached);
    }
}
