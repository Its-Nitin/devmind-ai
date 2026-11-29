package com.devmind.evaluation.internal.domain;

import java.util.List;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/**
 * A QA benchmark file, {@code evaluation/datasets/qa-<repo>.yaml} (architecture §13), as written. {@link
 * DatasetValidator} checks it before anything runs.
 *
 * @param datasetVersion bumped whenever questions or labels change
 * @param target the {@code evaluation/targets.yaml} ID of the repository the questions are about
 * @param revision the pinned commit the labels were read at
 * @param questions in file order
 */
public record Dataset(int datasetVersion, String target, String revision, List<Question> questions) {

    public Dataset {
        Objects.requireNonNull(target, "target");
        Objects.requireNonNull(revision, "revision");
        questions = List.copyOf(Objects.requireNonNullElse(questions, List.of()));
    }

    /**
     * One benchmark question.
     *
     * @param category one of {@link DatasetValidator#CATEGORIES}
     * @param split {@code dev} (may inform tuning) or {@code holdout} (reported, never tuned against)
     * @param revision the commit to ask at, if not the dataset's (e.g. the injection fixture)
     * @param expected the evidence a correct retrieval contains; empty for questions that must abstain
     * @param mustAbstain whether the repository has no answer, so a model must say so (M4)
     * @param notes the labeller's gist and how the label was verified
     */
    public record Question(
            String id,
            String category,
            String split,
            @Nullable String revision,
            String question,
            List<Expected> expected,
            boolean mustAbstain,
            @Nullable String notes) {

        public Question {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(category, "category");
            Objects.requireNonNull(split, "split");
            Objects.requireNonNull(question, "question");
            expected = List.copyOf(Objects.requireNonNullElse(expected, List.of()));
        }

        /** The commit this question is asked at. */
        public String revisionOr(String datasetRevision) {
            return revision == null ? datasetRevision : revision;
        }
    }

    /**
     * One expected evidence item.
     *
     * @param path repository-relative, {@code /}-separated
     * @param symbol {@code Type#member(ParamTypes)} or a type name, as in a symbol key without its package
     * @param lines {@code "start-end"} or {@code "line"}, 1-based and inclusive
     */
    public record Expected(
            String path, @Nullable String symbol, @Nullable String lines) {

        public Expected {
            Objects.requireNonNull(path, "path");
        }

        /**
         * Returns the parsed {@link #lines}, or null without lines.
         *
         * @throws IllegalArgumentException if {@link #lines} isn't {@code start-end} or {@code line}
         */
        public @Nullable LineRange lineRange() {
            return lines == null ? null : LineRange.parse(lines);
        }
    }
}
