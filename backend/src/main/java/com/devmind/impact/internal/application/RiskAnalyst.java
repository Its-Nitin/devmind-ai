package com.devmind.impact.internal.application;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.OutputSchemas;
import com.devmind.ai.PromptRef;
import com.devmind.ai.PromptRegistry;
import com.devmind.ai.RenderedPrompt;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.impact.internal.domain.ChangedSymbol;
import com.devmind.impact.internal.domain.FileChange;
import com.devmind.impact.internal.domain.Finding;
import com.devmind.impact.internal.domain.Impact;
import com.devmind.impact.internal.domain.InferredFindings;
import com.devmind.impact.internal.domain.RiskAnalysis;
import com.devmind.impact.internal.domain.RiskEvidencePacker;
import com.devmind.impact.internal.domain.RiskModelOutput;
import com.devmind.impact.internal.domain.RiskPrompt;
import com.devmind.impact.internal.domain.SourceContents;
import com.devmind.impact.internal.domain.SymbolTable;
import com.devmind.indexing.IndexedRevision;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;

/**
 * Asks the model for risks the VERIFIED rules don't cover, and keeps only what survives validation as INFERRED
 * findings (M5 step 8, AI-5, AI-12). A model that times out, fails or never gives valid output costs the report its
 * INFERRED findings and adds a warning, nothing more (AI-4).
 */
@Component
class RiskAnalyst {

    static final String PURPOSE = "impact-risk";
    static final PromptRef PROMPT = new PromptRef("impact-risk", 1);

    /** The start of every warning about a missing AI analysis; the reason follows. */
    static final String UNAVAILABLE = "AI risk analysis unavailable: ";

    static final String NOTHING_FITS =
            "AI risk analysis skipped: no edit or impacted symbol fit the prompt's context budget.";

    /** The correlation ID's MDC key, set by the web filter (OBS-1); a job run gets a fresh ID. */
    static final String CORRELATION_MDC_KEY = "correlationId";

    private static final Logger log = LoggerFactory.getLogger(RiskAnalyst.class);

    private final PromptRegistry prompts;
    private final ChatModelPort chat;
    private final ImpactProperties properties;
    private final String outputSchema;

    RiskAnalyst(PromptRegistry prompts, OutputSchemas schemas, ChatModelPort chat, ImpactProperties properties) {
        this.prompts = prompts;
        this.chat = chat;
        this.properties = properties;
        this.outputSchema = schemas.of(RiskModelOutput.class);
    }

    /** What the analysis of one change needs: the deterministic results of steps 5–7. */
    record Input(
            IndexedRevision base,
            IndexedRevision head,
            List<FileChange> files,
            List<ChangedSymbol> changed,
            SymbolTable baseSymbols,
            SymbolTable headSymbols,
            Impact impact,
            List<Finding> verified,
            SourceContents contents) {}

    /**
     * The INFERRED findings and how they came about.
     *
     * @param warnings set when the model couldn't help; the report is still complete otherwise
     */
    record Inferred(List<Finding> findings, RiskAnalysis analysis, List<String> warnings) {}

    /**
     * Runs the analysis; calls the model at most once, plus the port's one repair (AI-4). No transaction is open
     * (SPRING-2).
     */
    Inferred infer(long projectId, Input input) {
        if (input.changed().isEmpty()) {
            return new Inferred(List.of(), RiskAnalysis.skipped(0, 0), List.of());
        }
        RiskEvidencePacker.Pack pack = RiskEvidencePacker.pack(
                input.files(),
                input.baseSymbols(),
                input.headSymbols(),
                input.impact(),
                input.contents(),
                properties.risk().limits());
        if (pack.evidence().isEmpty()) {
            return new Inferred(
                    List.of(), RiskAnalysis.skipped(pack.diffLeftOut(), pack.impactedLeftOut()), List.of(NOTHING_FITS));
        }

        StructuredResult<RiskModelOutput> result = chat.generate(request(projectId, input, pack));
        RiskModelOutput output = result.value();
        if (output == null) {
            log.warn("The impact-risk call ended {}; only VERIFIED findings are reported", result.outcome());
            return new Inferred(
                    List.of(),
                    new RiskAnalysis(
                            RiskAnalysis.Status.UNAVAILABLE,
                            pack.evidence().size(),
                            pack.diffLeftOut(),
                            pack.impactedLeftOut(),
                            0,
                            0,
                            0,
                            0,
                            result.callId(),
                            result.model(),
                            result.usage().inputTokens(),
                            result.usage().outputTokens(),
                            result.latency().toMillis(),
                            result.cached()),
                    List.of(UNAVAILABLE + reason(result.outcome())));
        }
        InferredFindings.Result validated = InferredFindings.validate(output, pack.evidence(), input.verified());
        return new Inferred(
                validated.findings(),
                new RiskAnalysis(
                        RiskAnalysis.Status.COMPLETED,
                        pack.evidence().size(),
                        pack.diffLeftOut(),
                        pack.impactedLeftOut(),
                        validated.droppedFindings(),
                        validated.droppedCitations(),
                        validated.duplicatesOfVerified(),
                        validated.mergedDuplicates(),
                        result.callId(),
                        result.model(),
                        result.usage().inputTokens(),
                        result.usage().outputTokens(),
                        result.latency().toMillis(),
                        result.cached()),
                List.of());
    }

    private StructuredRequest<RiskModelOutput> request(long projectId, Input input, RiskEvidencePacker.Pack pack) {
        RenderedPrompt prompt = prompts.render(
                PROMPT,
                RiskPrompt.vars(
                        input.base().commitSha(),
                        input.head().commitSha(),
                        input.changed(),
                        input.verified(),
                        List.copyOf(pack.evidence().values())));
        ImpactProperties.Risk budget = properties.risk();
        return new StructuredRequest<>(
                PURPOSE,
                prompt.ref(),
                prompt.system(),
                prompt.user(),
                RiskModelOutput.class,
                outputSchema,
                budget.maxOutputTokens(),
                budget.temperature(),
                budget.timeout(),
                projectId,
                correlationId());
    }

    private static String reason(StructuredResult.Outcome outcome) {
        return switch (outcome) {
            case TIMEOUT -> "the model timed out. Only VERIFIED findings are listed.";
            case ERROR -> "the model server failed or couldn't be reached. Only VERIFIED findings are listed.";
            case INVALID_OUTPUT -> "the model's answer couldn't be validated. Only VERIFIED findings are listed.";
            case OK, REPAIRED -> throw new IllegalArgumentException("a successful call has a value");
        };
    }

    private static String correlationId() {
        String id = MDC.get(CORRELATION_MDC_KEY);
        return id == null || id.isBlank() ? UUID.randomUUID().toString() : id;
    }
}
