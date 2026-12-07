package com.devmind.qa.internal.domain;

import com.devmind.qa.CitedEvidence;
import com.devmind.shared.UnavailableException;
import java.io.Serial;
import java.util.List;
import java.util.Map;

/**
 * The chat model timed out or failed, after the port's one retry (architecture §8.3). Maps to a 503 that still carries
 * the retrieved evidence, so the user sees what was found even without an answer.
 */
public class ModelUnavailableException extends UnavailableException {

    @Serial
    private static final long serialVersionUID = 1L;

    /** The problem code (API-3). */
    public static final String CODE = "model-unavailable";

    private final String revision;
    private final transient List<CitedEvidence> evidence;

    /**
     * @param revision the full commit SHA the evidence belongs to
     * @param evidence the evidence the model was given, in packed order
     */
    public ModelUnavailableException(String revision, List<CitedEvidence> evidence) {
        super(CODE, "The chat model is unavailable right now. The evidence found for the question is included.");
        this.revision = revision;
        this.evidence = List.copyOf(evidence);
    }

    @Override
    public Map<String, Object> properties() {
        return Map.of("revision", revision, "evidence", evidence);
    }
}
