package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.Dataset.Expected;
import com.devmind.evaluation.internal.domain.Dataset.Question;
import java.io.Serial;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks a dataset before a run (M3 step 5), so a broken label fails loudly instead of scoring as a miss. Path
 * existence needs the index, so the runner checks that separately.
 */
public final class DatasetValidator {

    /** The question categories, in the order reports list them (architecture §13). */
    public static final List<String> CATEGORIES = List.of(
            "symbol_lookup",
            "explanation",
            "cross_file_trace",
            "dependency_callers",
            "config_behaviour",
            "abstention",
            "prompt_injection");

    /** The splits a question can be in. */
    public static final List<String> SPLITS = List.of("dev", "holdout");

    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}");
    private static final Pattern ID = Pattern.compile("[a-z0-9][a-z0-9_-]{0,31}");

    private DatasetValidator() {}

    /** A dataset that fails validation; the message lists every problem, by question ID. */
    public static final class DatasetInvalidException extends IllegalArgumentException {

        @Serial
        private static final long serialVersionUID = 1L;

        public DatasetInvalidException(List<String> problems) {
            super("The dataset is invalid:\n  " + String.join("\n  ", problems));
        }
    }

    /**
     * Checks {@code dataset}.
     *
     * @throws DatasetInvalidException listing every problem found, if there's any
     */
    public static void validate(Dataset dataset) {
        List<String> problems = new ArrayList<>();
        if (dataset.datasetVersion() < 1) {
            problems.add("datasetVersion must be at least 1");
        }
        if (dataset.target().isBlank()) {
            problems.add("target is missing");
        }
        if (!COMMIT.matcher(dataset.revision()).matches()) {
            problems.add("revision must be a full lowercase commit SHA");
        }
        if (dataset.questions().isEmpty()) {
            problems.add("there are no questions");
        }
        Set<String> ids = new HashSet<>();
        for (Question question : dataset.questions()) {
            String id = question.id();
            if (!ID.matcher(id).matches()) {
                problems.add("'" + id + "': ids are lowercase letters, digits, '_' and '-'");
            }
            if (!ids.add(id)) {
                problems.add(id + ": the id is used twice");
            }
            check(question, problems);
        }
        if (!problems.isEmpty()) {
            throw new DatasetInvalidException(problems);
        }
    }

    private static void check(Question question, List<String> problems) {
        String id = question.id();
        if (!CATEGORIES.contains(question.category())) {
            problems.add(id + ": unknown category '" + question.category() + "'");
        }
        if (!SPLITS.contains(question.split())) {
            problems.add(id + ": split must be dev or holdout, not '" + question.split() + "'");
        }
        if (question.question().isBlank()) {
            problems.add(id + ": the question is empty");
        }
        String revision = question.revision();
        if (revision != null && !COMMIT.matcher(revision).matches()) {
            problems.add(id + ": revision must be a full lowercase commit SHA");
        }
        if (question.mustAbstain() && !question.expected().isEmpty()) {
            problems.add(id + ": a question that must abstain can't expect evidence");
        }
        if (!question.mustAbstain() && question.expected().isEmpty()) {
            problems.add(id + ": a question that doesn't abstain needs expected evidence");
        }
        for (Expected expected : question.expected()) {
            check(id, expected, problems);
        }
    }

    private static void check(String id, Expected expected, List<String> problems) {
        String path = expected.path();
        if (path.isBlank()
                || path.startsWith("/")
                || path.contains("\\")
                || List.of(path.split("/", -1)).contains("..")) {
            problems.add(id + ": '" + path + "' isn't a repository-relative path");
        }
        String symbol = expected.symbol();
        if (symbol != null && symbol.isBlank()) {
            problems.add(id + ": an empty symbol for " + path);
        }
        try {
            expected.lineRange();
        } catch (IllegalArgumentException ex) {
            problems.add(id + ": " + ex.getMessage() + " (" + path + ")");
        }
    }
}
