package com.devmind.evaluation.internal.application;

import com.devmind.evaluation.internal.domain.Dataset;
import com.devmind.evaluation.internal.domain.Dataset.Expected;
import com.devmind.evaluation.internal.domain.Dataset.Question;
import com.devmind.evaluation.internal.domain.DatasetValidator;
import com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException;
import com.devmind.evaluation.internal.report.DatasetFile;
import com.devmind.identity.UserDirectory;
import com.devmind.identity.UserId;
import com.devmind.indexing.IndexedRevision;
import com.devmind.indexing.IndexingApi;
import com.devmind.project.ProjectAccessPolicy;
import com.devmind.project.ProjectId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/**
 * What every dataset run does first (M3 step 5, M4 step 8): load and validate the dataset, check the runner's user owns
 * the project (SEC-1), make sure every commit the split asks at is indexed, and check each expected file is in its
 * revision.
 */
@Profile("eval")
@Component
class RunPreparation {

    private final DatasetFile datasets;
    private final UserDirectory users;
    private final ProjectAccessPolicy accessPolicy;
    private final RevisionPreparation revisions;
    private final IndexingApi indexing;

    RunPreparation(
            DatasetFile datasets,
            UserDirectory users,
            ProjectAccessPolicy accessPolicy,
            RevisionPreparation revisions,
            IndexingApi indexing) {
        this.datasets = datasets;
        this.users = users;
        this.accessPolicy = accessPolicy;
        this.revisions = revisions;
        this.indexing = indexing;
    }

    /**
     * A run ready to go.
     *
     * @param questions the split's questions, in file order
     * @param projectInternalId the project, authorized for the runner's user
     * @param indexed the READY revision of every commit asked at, in order of first use
     */
    record Prepared(
            DatasetFile.Loaded loaded,
            List<Question> questions,
            long projectInternalId,
            Map<String, IndexedRevision> indexed) {

        Prepared {
            questions = List.copyOf(questions);
            indexed = Collections.unmodifiableMap(new LinkedHashMap<>(indexed));
        }

        Dataset dataset() {
            return loaded.dataset();
        }

        /** The commit {@code question} is asked at. */
        String commit(Question question) {
            return question.revisionOr(dataset().revision());
        }
    }

    /**
     * Prepares a run of {@code settings}.
     *
     * @throws DatasetInvalidException if the dataset is invalid, the split is empty, or a question expects a file its
     *     revision lacks
     * @throws IllegalStateException if the owner doesn't exist, no project is named, or a revision can't be indexed
     * @throws com.devmind.shared.NotFoundException ({@code project-not-found}) if the owner doesn't own the project
     */
    Prepared prepare(EvaluationProperties settings) {
        DatasetFile.Loaded loaded = datasets.read(settings.datasetPath());
        Dataset dataset = loaded.dataset();
        DatasetValidator.validate(dataset);
        List<Question> questions = dataset.questions().stream()
                .filter(question -> settings.split().includes(question.split()))
                .toList();
        if (questions.isEmpty()) {
            throw new DatasetInvalidException(List.of("the " + settings.split() + " split has no questions"));
        }

        UserId owner = users.findByEmail(settings.ownerEmail())
                .orElseThrow(() -> new IllegalStateException("No user " + settings.ownerEmail() + " to run as"));
        ProjectId project = new ProjectId(settings.requireProjectId());
        long projectInternalId = accessPolicy.requireOwner(owner, project);

        Set<String> commits = new LinkedHashSet<>();
        questions.forEach(question -> commits.add(question.revisionOr(dataset.revision())));
        Map<String, IndexedRevision> indexed = new LinkedHashMap<>();
        for (String commit : commits) {
            indexed.put(
                    commit,
                    revisions.ready(
                            owner,
                            project,
                            projectInternalId,
                            commit,
                            settings.indexTimeout(),
                            settings.indexPollInterval()));
        }
        checkPaths(dataset, questions, indexed);
        return new Prepared(loaded, questions, projectInternalId, indexed);
    }

    /** Fails if a question expects a file its revision doesn't have: the label is wrong, not the run. */
    private void checkPaths(Dataset dataset, List<Question> questions, Map<String, IndexedRevision> indexed) {
        List<String> problems = new ArrayList<>();
        for (Question question : questions) {
            IndexedRevision revision = Objects.requireNonNull(indexed.get(question.revisionOr(dataset.revision())));
            List<String> paths =
                    question.expected().stream().map(Expected::path).distinct().toList();
            for (String missing : indexing.missingPaths(revision.revisionId(), paths)) {
                problems.add(question.id() + ": " + missing + " isn't in revision " + revision.commitSha());
            }
        }
        if (!problems.isEmpty()) {
            throw new DatasetInvalidException(problems);
        }
    }
}
