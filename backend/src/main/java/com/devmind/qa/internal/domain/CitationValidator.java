package com.devmind.qa.internal.domain;

import com.devmind.qa.CitedEvidence;
import com.devmind.qa.QaOutcome;
import com.devmind.qa.ValidatedClaim;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.SequencedMap;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks a validated model answer's citations against the evidence the model was given (ADR-0008, AI-5). The model
 * names evidence IDs only; this keeps the ones the server issued, drops and counts the rest, and decides what can be
 * shown. Pure: no I/O, no clock, no metrics.
 */
public final class CitationValidator {

    /** Prefix of a claim that lost every citation, moved to the uncertainties (architecture §8.2). */
    static final String UNVERIFIED = "Unverified: ";

    /** Shown instead of an answer whose claims cite nothing the model was given. */
    static final String NO_VALID_CITATIONS_WARNING =
            "The model's answer cited no evidence it was given, so it isn't shown. The evidence it saw is listed.";

    /**
     * An inline marker such as {@code [E3]}, with the one space before it, so removing an unknown one leaves no gap.
     * The shape matches {@link Claim}'s ID pattern; case-sensitive like every ID comparison here.
     */
    private static final Pattern MARKER = Pattern.compile(" ?\\[(E\\d{1,3})]");

    private CitationValidator() {}

    /**
     * What validation decided.
     *
     * @param outcome what can be shown
     * @param droppedCitations evidence IDs removed from claims and answer text, each occurrence counted
     */
    public record Validated(QaOutcome outcome, int droppedCitations) {}

    /**
     * Validates {@code output}'s citations.
     *
     * <ol>
     *   <li>The model abstained ({@code insufficientEvidence}): {@code InsufficientEvidence(MODEL_ABSTAINED)}, with all
     *       the evidence as nearest and the model's uncertainties (what's missing).
     *   <li>Each claim keeps the IDs in {@code evidence}, without duplicates; a claim left with none becomes an
     *       {@code Unverified: } uncertainty. Unknown inline markers are removed from the answer text.
     *   <li>No claim kept an ID: {@code EvidenceOnly(NO_VALID_CITATIONS)}. Otherwise {@code Answered}.
     * </ol>
     *
     * @param output the model's answer, already schema-validated (AI-3)
     * @param evidence what the model was given, by evidence ID, in packed order
     */
    public static Validated validate(QaModelOutput output, SequencedMap<String, CitedEvidence> evidence) {
        List<CitedEvidence> all = List.copyOf(evidence.values());
        if (output.insufficientEvidence()) {
            return new Validated(
                    new QaOutcome.InsufficientEvidence(QaOutcome.MODEL_ABSTAINED, all, output.uncertainties()), 0);
        }

        Set<String> cited = new LinkedHashSet<>();
        CleanAnswer answer = cleanAnswer(output.answer(), evidence, cited);
        int dropped = answer.dropped();

        List<ValidatedClaim> claims = new ArrayList<>();
        List<String> uncertainties = new ArrayList<>(output.uncertainties());
        for (Claim claim : output.claims()) {
            Set<String> kept = new LinkedHashSet<>();
            for (String id : claim.evidenceIds()) {
                if (evidence.containsKey(id)) {
                    kept.add(id);
                } else {
                    dropped++;
                }
            }
            if (kept.isEmpty()) {
                uncertainties.add(UNVERIFIED + claim.text());
            } else {
                claims.add(new ValidatedClaim(claim.text(), List.copyOf(kept)));
                cited.addAll(kept);
            }
        }

        if (claims.isEmpty()) {
            return new Validated(
                    new QaOutcome.EvidenceOnly(QaOutcome.NO_VALID_CITATIONS, all, List.of(NO_VALID_CITATIONS_WARNING)),
                    dropped);
        }
        List<CitedEvidence> citations = cited.stream()
                .map(id -> Objects.requireNonNull(evidence.get(id)))
                .toList();
        return new Validated(
                new QaOutcome.Answered(
                        answer.text(), claims, citations, uncertainties, output.suggestedTests(), dropped),
                dropped);
    }

    /** The evidence IDs of the inline markers in {@code answer}, in text order, repeats included. */
    public static List<String> markers(String answer) {
        Matcher marker = MARKER.matcher(answer);
        List<String> ids = new ArrayList<>();
        while (marker.find()) {
            ids.add(marker.group(1));
        }
        return List.copyOf(ids);
    }

    private record CleanAnswer(String text, int dropped) {}

    /** Removes markers of IDs the model wasn't given; records the kept ones in {@code cited}, in text order. */
    private static CleanAnswer cleanAnswer(String answer, Map<String, CitedEvidence> evidence, Set<String> cited) {
        Matcher marker = MARKER.matcher(answer);
        int dropped = 0;
        StringBuilder cleaned = new StringBuilder(answer.length());
        while (marker.find()) {
            String id = marker.group(1);
            if (evidence.containsKey(id)) {
                cited.add(id);
                marker.appendReplacement(cleaned, Matcher.quoteReplacement(marker.group()));
            } else {
                dropped++;
                marker.appendReplacement(cleaned, "");
            }
        }
        marker.appendTail(cleaned);
        return new CleanAnswer(cleaned.toString(), dropped);
    }
}
