package com.devmind.ai.internal.chat;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.ai.StructuredResult.Outcome;
import com.devmind.ai.Usage;
import com.devmind.ai.internal.persistence.LlmCallQueries;
import com.devmind.ai.internal.persistence.LlmCallQueries.LlmCall;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.time.Clock;
import java.time.Duration;
import java.util.Objects;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The {@link ChatModelPort}: runs {@link StructuredChatModel}, then writes one {@code llm_call} row per logical call
 * in its own short transaction (AI-2) and returns the result linked to it, so the row survives a caller's rollback and no transaction stays open during
 * the model call. Also records metrics. Rows and metrics never hold prompt or response content (AI-13).
 *
 * <p>An unexpected exception is audited as {@code ERROR} and rethrown. A failed audit write propagates: a call must
 * not go unaudited silently.
 */
final class AuditingChatModelPort implements ChatModelPort {

    private static final int MAX_MODEL_LENGTH = 200;

    private final StructuredChatModel delegate;
    private final LlmCallQueries queries;
    private final TransactionTemplate auditTransaction;
    private final MeterRegistry meters;
    private final Clock clock;
    private final Counter inputTokens;
    private final Counter outputTokens;

    AuditingChatModelPort(
            StructuredChatModel delegate,
            LlmCallQueries queries,
            PlatformTransactionManager transactionManager,
            MeterRegistry meters,
            Clock clock) {
        this.delegate = delegate;
        this.queries = queries;
        this.auditTransaction = new TransactionTemplate(transactionManager);
        this.auditTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.meters = meters;
        this.clock = clock;
        this.inputTokens = tokenCounter(meters, "input");
        this.outputTokens = tokenCounter(meters, "output");
    }

    @Override
    public <T> StructuredResult<T> generate(StructuredRequest<T> request) {
        long start = System.nanoTime();
        StructuredResult<T> result;
        try {
            result = delegate.generate(request);
        } catch (RuntimeException e) {
            audit(
                    request,
                    Outcome.ERROR,
                    Usage.UNKNOWN,
                    Duration.ofNanos(System.nanoTime() - start),
                    delegate.configuredModel());
            throw e;
        }
        long callId = audit(request, result.outcome(), result.usage(), result.latency(), result.model());
        return result.withCallId(callId);
    }

    /** Writes the row and records the metrics; returns the row's ID. */
    private long audit(StructuredRequest<?> request, Outcome outcome, Usage usage, Duration latency, String model) {
        String storedModel = model.length() > MAX_MODEL_LENGTH ? model.substring(0, MAX_MODEL_LENGTH) : model;
        LlmCall row = new LlmCall(
                request.projectId(),
                request.purpose(),
                delegate.provider(),
                storedModel,
                request.prompt().id(),
                request.prompt().version(),
                usage.inputTokens(),
                usage.outputTokens(),
                (int) Math.min(Integer.MAX_VALUE, latency.toMillis()),
                outcome.name(),
                request.correlationId(),
                clock.instant());
        Long id = auditTransaction.execute(status -> queries.insert(row));

        Timer.builder("devmind.llm.latency")
                .description("Wall time per logical chat call, retries included")
                .tag("purpose", request.purpose())
                .tag("model", storedModel)
                .register(meters)
                .record(latency);
        Counter.builder("devmind.llm.outcome")
                .description("Logical chat calls by outcome")
                .tag("purpose", request.purpose())
                .tag("outcome", outcome.name())
                .register(meters)
                .increment();
        Integer input = usage.inputTokens();
        if (input != null) {
            inputTokens.increment(input);
        }
        Integer output = usage.outputTokens();
        if (output != null) {
            outputTokens.increment(output);
        }
        return Objects.requireNonNull(id, "the audit insert returns the row ID");
    }

    private static Counter tokenCounter(MeterRegistry meters, String direction) {
        return Counter.builder("devmind.llm.tokens")
                .description("Tokens used by chat calls")
                .tag("direction", direction)
                .register(meters);
    }
}
