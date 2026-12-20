package com.devmind.qa.internal.application;

import com.devmind.ai.ChatModelPort;
import com.devmind.ai.OutputSchemas;
import com.devmind.ai.PromptRef;
import com.devmind.ai.PromptRegistry;
import com.devmind.ai.RenderedPrompt;
import com.devmind.ai.StructuredRequest;
import com.devmind.ai.StructuredResult;
import com.devmind.identity.UserId;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import com.devmind.qa.CitedEvidence;
import com.devmind.qa.QaApi;
import com.devmind.qa.QaOutcome;
import com.devmind.qa.QaTrace;
import com.devmind.qa.internal.domain.AbstentionGate;
import com.devmind.qa.internal.domain.CitationValidator;
import com.devmind.qa.internal.domain.ConversationNotFoundException;
import com.devmind.qa.internal.domain.ModelUnavailableException;
import com.devmind.qa.internal.domain.QaModelOutput;
import com.devmind.qa.internal.persistence.ConversationQueries;
import com.devmind.qa.internal.persistence.ConversationQueries.NewMessage;
import com.devmind.retrieval.Evidence;
import com.devmind.retrieval.RetrievalApi;
import com.devmind.retrieval.RetrievalResult;
import com.devmind.retrieval.RetrieverRun;
import com.devmind.retrieval.Via;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.UUID;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Answers a question about one indexed revision with validated citations (architecture §6, M4 step 6). Retrieval and
 * the model call run outside any transaction (SPRING-2); both messages are stored together in one short one at the end.
 * A model timeout or failure stores nothing and becomes a 503 that still carries the evidence.
 */
@Service
public class QaService implements QaApi {

    static final String PURPOSE = "qa-answer";
    /** The prompt without graph expansion (M4). */
    static final PromptRef PROMPT = new PromptRef("qa-answer", 1);

    /**
     * The prompt with graph expansion: v1 plus the {@code via} attribute and one rule explaining it (M5 step 4, owner
     * decision 2026-12-15), so Experiment B measures one change.
     */
    static final PromptRef GRAPH_PROMPT = new PromptRef("qa-answer", 2);

    /** The correlation ID's MDC key, set by the shared web filter for every request (OBS-1). */
    static final String CORRELATION_MDC_KEY = "correlationId";

    static final String MODEL_OUTPUT_INVALID_WARNING =
            "The model's answer couldn't be validated, so it isn't shown. The evidence it saw is listed.";

    /**
     * Characters that must not reach a quoted attribute of an evidence tag: a path or symbol with one could add
     * attributes to its own block (step 2's open point). Such evidence is left out of the prompt.
     */
    private static final Pattern UNSAFE_ATTRIBUTE = Pattern.compile("[\"<>\\p{Cntrl}]");

    private static final int SHORT_SHA = 7;

    private static final Logger log = LoggerFactory.getLogger(QaService.class);

    private final ProjectAccessPolicy accessPolicy;
    private final IndexingApi indexing;
    private final RetrievalApi retrieval;
    private final PromptRegistry prompts;
    private final ChatModelPort chat;
    private final ConversationQueries conversations;
    private final TransactionTemplate transaction;
    private final JsonMapper json;
    private final Clock clock;
    private final QaProperties properties;
    private final String outputSchema;
    private final Counter droppedCitations;

    QaService(
            ProjectAccessPolicy accessPolicy,
            IndexingApi indexing,
            RetrievalApi retrieval,
            PromptRegistry prompts,
            OutputSchemas schemas,
            ChatModelPort chat,
            ConversationQueries conversations,
            PlatformTransactionManager transactionManager,
            JsonMapper json,
            Clock clock,
            MeterRegistry meters,
            QaProperties properties) {
        this.accessPolicy = accessPolicy;
        this.indexing = indexing;
        this.retrieval = retrieval;
        this.prompts = prompts;
        this.chat = chat;
        this.conversations = conversations;
        this.transaction = new TransactionTemplate(transactionManager);
        this.json = json;
        this.clock = clock;
        this.properties = properties;
        this.outputSchema = schemas.of(QaModelOutput.class);
        this.droppedCitations = Counter.builder("devmind.citations.dropped")
                .description("Evidence IDs a model cited without having been given them (AI-5)")
                .register(meters);
    }

    /**
     * What a question produced.
     *
     * @param conversationId the conversation it was stored in, new or given
     * @param revision the full commit SHA it was answered at (API-7)
     */
    public record ChatResult(UUID conversationId, String revision, QaAnswer answer) {}

    /**
     * Answers {@code question} at {@code revision} of a project {@code user} owns, and stores the question and the
     * answer in a conversation.
     *
     * @param conversationId the conversation to continue; null starts a new one
     * @throws com.devmind.shared.NotFoundException ({@code project-not-found}) if {@code user} doesn't own the project,
     *     checked first (SEC-1, API-8); ({@code conversation-not-found}) if the conversation isn't the user's in this
     *     project; ({@code revision-not-found}) if there's no such revision
     * @throws com.devmind.shared.ConflictException if the revision isn't READY, is ambiguous, or is outdated
     * @throws ModelUnavailableException if the model timed out or failed; nothing is stored
     * @throws com.devmind.ai.EmbeddingUnavailableException if the embedding model can't tell which model it serves
     */
    public ChatResult ask(
            UserId user, ProjectId project, String question, String revision, @Nullable UUID conversationId) {
        long projectId = accessPolicy.requireOwner(user, project);
        Long conversation = conversationId == null
                ? null
                : conversations
                        .find(conversationId, projectId, user.value())
                        .orElseThrow(ConversationNotFoundException::new);
        IndexedRevision indexed = indexing.readyRevision(projectId, revision);

        Run run = run(projectId, indexed, question);
        QaOutcome outcome = run.outcome();
        if (outcome == null) {
            throw new ModelUnavailableException(
                    indexed.commitSha(), List.copyOf(run.evidence().values()));
        }
        StructuredResult<QaModelOutput> model = run.model();
        QaAnswer answer = QaAnswer.of(
                outcome,
                run.warnings(),
                new QaAnswer.Diagnostics(
                        run.retrievalMillis(),
                        model == null ? null : model.latency().toMillis(),
                        run.droppedCitations(),
                        model == null ? null : model.model()));

        Long callId = model == null ? null : model.callId();
        UUID stored =
                store(user, projectId, conversationId, conversation, indexed.revisionId(), question, answer, callId);
        return new ChatResult(stored, indexed.commitSha(), answer);
    }

    @Override
    public QaTrace trace(long projectInternalId, String commitSha, String question) {
        IndexedRevision indexed = indexing.readyRevision(projectInternalId, commitSha);
        Run run = run(projectInternalId, indexed, question);
        AbstentionGate.Signals signals = run.gate().signals();
        StructuredResult<QaModelOutput> model = run.model();
        return new QaTrace(
                indexed.commitSha(),
                run.outcome(),
                List.copyOf(run.evidence().values()),
                new QaTrace.Gate(
                        run.gate().clears(),
                        signals.evidenceItems(),
                        signals.exactSymbolHit(),
                        signals.bestVectorSimilarity(),
                        signals.lexicalTopScore()),
                model == null ? null : modelCall(model),
                run.droppedCitations(),
                run.retrievalMillis(),
                run.warnings());
    }

    @Override
    public Settings settings() {
        QaProperties.Answer answer = properties.answer();
        AbstentionGate.Thresholds thresholds = properties.abstain().thresholds();
        return new Settings(
                prompt().id(),
                prompt().version(),
                answer.maxOutputTokens(),
                answer.temperature(),
                answer.timeout(),
                thresholds.minVectorSimilarity(),
                thresholds.minLexicalScore());
    }

    /**
     * One answer's steps, shared by the chat endpoint and the evaluation trace.
     *
     * @param evidence what the model may cite, by evidence ID, in packed order
     * @param model the model call; null when the gate abstained
     * @param outcome what can be shown; null when the model timed out or failed
     */
    private record Run(
            SequencedMap<String, CitedEvidence> evidence,
            List<String> warnings,
            long retrievalMillis,
            AbstentionGate.Decision gate,
            @Nullable StructuredResult<QaModelOutput> model,
            @Nullable QaOutcome outcome,
            int droppedCitations) {}

    /** Retrieves, gates, calls the model and validates its citations; stores nothing. */
    private Run run(long projectId, IndexedRevision indexed, String question) {
        RetrievalResult retrieved =
                retrieval.retrieve(projectId, indexed.commitSha(), question, retrieval.defaultConfig());
        List<String> warnings = retrieverWarnings(retrieved);
        List<Evidence> safe = quotable(retrieved.evidence());
        SequencedMap<String, CitedEvidence> evidence = cited(safe, indexed.commitSha());
        long retrievalMs = retrieved.diagnostics().totalMillis();

        AbstentionGate.Decision gate =
                AbstentionGate.decide(retrieved, properties.abstain().thresholds());
        if (!gate.clears() || evidence.isEmpty()) {
            log.debug("Abstained before the model: {}", gate.signals());
            return new Run(
                    evidence,
                    warnings,
                    retrievalMs,
                    gate,
                    null,
                    new QaOutcome.InsufficientEvidence(
                            QaOutcome.NO_RELEVANT_EVIDENCE, List.copyOf(evidence.values()), List.of()),
                    0);
        }
        StructuredResult<QaModelOutput> result = chat.generate(request(projectId, question, indexed, safe));
        return switch (result.outcome()) {
            case OK, REPAIRED -> {
                CitationValidator.Validated validated =
                        CitationValidator.validate(Objects.requireNonNull(result.value()), evidence);
                droppedCitations.increment(validated.droppedCitations());
                yield new Run(
                        evidence,
                        warnings,
                        retrievalMs,
                        gate,
                        result,
                        validated.outcome(),
                        validated.droppedCitations());
            }
            case INVALID_OUTPUT ->
                new Run(
                        evidence,
                        warnings,
                        retrievalMs,
                        gate,
                        result,
                        new QaOutcome.EvidenceOnly(
                                QaOutcome.MODEL_OUTPUT_INVALID,
                                List.copyOf(evidence.values()),
                                List.of(MODEL_OUTPUT_INVALID_WARNING)),
                        0);
            case TIMEOUT, ERROR -> new Run(evidence, warnings, retrievalMs, gate, result, null, 0);
        };
    }

    private static QaTrace.ModelCall modelCall(StructuredResult<QaModelOutput> result) {
        QaModelOutput output = result.value();
        return new QaTrace.ModelCall(
                result.outcome(),
                result.model(),
                result.usage(),
                result.latency().toMillis(),
                result.cached(),
                result.validationErrors(),
                output == null
                        ? null
                        : new QaTrace.RawAnswer(
                                output.answer(),
                                CitationValidator.markers(output.answer()),
                                output.claims().stream()
                                        .map(claim -> new QaTrace.RawClaim(claim.text(), claim.evidenceIds()))
                                        .toList(),
                                output.uncertainties(),
                                output.suggestedTests(),
                                output.insufficientEvidence()));
    }

    private StructuredRequest<QaModelOutput> request(
            long projectId, String question, IndexedRevision revision, List<Evidence> evidence) {
        PromptRef ref = prompt();
        RenderedPrompt prompt = prompts.render(
                ref,
                Map.of(
                        "shortSha", revision.commitSha().substring(0, SHORT_SHA),
                        "question", question,
                        "evidence", promptEvidence(evidence, ref)));
        QaProperties.Answer budget = properties.answer();
        return new StructuredRequest<>(
                PURPOSE,
                prompt.ref(),
                prompt.system(),
                prompt.user(),
                QaModelOutput.class,
                outputSchema,
                budget.maxOutputTokens(),
                budget.temperature(),
                budget.timeout(),
                projectId,
                correlationId());
    }

    /** Stores the question and the answer in one short transaction, creating the conversation if needed. */
    private UUID store(
            UserId user,
            long projectId,
            @Nullable UUID conversationId,
            @Nullable Long conversation,
            long revisionId,
            String question,
            QaAnswer answer,
            @Nullable Long callId) {
        Instant asked = clock.instant();
        String answerJson = json.writeValueAsString(answer);
        String answerText =
                answer.answer() != null ? answer.answer() : answer.mode().name();
        return Objects.requireNonNull(transaction.execute(status -> {
            UUID publicId = conversationId == null ? UUID.randomUUID() : conversationId;
            long id = conversation != null
                    ? conversation
                    : conversations.insertConversation(publicId, projectId, user.value(), asked);
            conversations.insertMessage(id, new NewMessage("USER", question, revisionId, null, null, asked));
            conversations.insertMessage(
                    id, new NewMessage("ASSISTANT", answerText, revisionId, answerJson, callId, clock.instant()));
            return publicId;
        }));
    }

    /** The evidence whose path and symbol can be quoted in an evidence tag; the rest never reaches the model. */
    static List<Evidence> quotable(List<Evidence> evidence) {
        List<Evidence> safe = new ArrayList<>();
        for (Evidence item : evidence) {
            String symbol = item.symbol();
            if (UNSAFE_ATTRIBUTE.matcher(item.path()).find()
                    || (symbol != null && UNSAFE_ATTRIBUTE.matcher(symbol).find())) {
                log.warn(
                        "Left evidence {} out of the prompt: its path or symbol can't be quoted safely",
                        item.evidenceId());
            } else {
                safe.add(item);
            }
        }
        return safe;
    }

    /** What the model may cite, by evidence ID, in packed order (ADR-0008). */
    private static SequencedMap<String, CitedEvidence> cited(List<Evidence> evidence, String commitSha) {
        SequencedMap<String, CitedEvidence> cited = new LinkedHashMap<>();
        for (Evidence item : evidence) {
            cited.put(
                    item.evidenceId(),
                    new CitedEvidence(
                            item.evidenceId(),
                            item.path(),
                            item.symbol(),
                            item.startLine(),
                            item.endLine(),
                            commitSha));
        }
        return cited;
    }

    /** The prompt version follows graph expansion, so the {@code via} labels reach the model exactly when it's on. */
    private PromptRef prompt() {
        return retrieval.defaultConfig().graphExpansion().enabled() ? GRAPH_PROMPT : PROMPT;
    }

    /**
     * The {@code evidence} section: an empty symbol leaves its attribute out. Only {@code qa-answer.v2} has the {@code
     * via} attribute, and templates reject values they don't use, so v1 gets none.
     */
    static List<Map<String, Object>> promptEvidence(List<Evidence> evidence, PromptRef prompt) {
        return evidence.stream()
                .map(item -> {
                    Map<String, Object> values = new LinkedHashMap<>();
                    values.put("id", item.evidenceId());
                    values.put("path", item.path());
                    values.put("startLine", item.startLine());
                    values.put("endLine", item.endLine());
                    values.put("symbol", Objects.requireNonNullElse(item.symbol(), ""));
                    if (prompt.equals(GRAPH_PROMPT)) {
                        Via via = item.via();
                        values.put("via", via == null ? "" : via.label());
                    }
                    values.put("content", item.content());
                    return values;
                })
                .toList();
    }

    /** A retriever that failed or timed out makes the evidence incomplete; say so (ERR-6). */
    static List<String> retrieverWarnings(RetrievalResult retrieved) {
        List<String> warnings = new ArrayList<>();
        for (RetrieverRun run : retrieved.diagnostics().runs()) {
            if (run.status() != RetrieverRun.Status.OK) {
                warnings.add("The " + run.retriever().name().toLowerCase(Locale.ROOT) + " search "
                        + (run.status() == RetrieverRun.Status.TIMED_OUT ? "timed out" : "failed")
                        + ", so the evidence may be incomplete.");
            }
        }
        return warnings;
    }

    private static String correlationId() {
        String id = MDC.get(CORRELATION_MDC_KEY);
        return id == null || id.isBlank() ? UUID.randomUUID().toString() : id;
    }
}
