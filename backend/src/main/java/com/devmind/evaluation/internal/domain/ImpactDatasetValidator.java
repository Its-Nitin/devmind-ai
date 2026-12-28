package com.devmind.evaluation.internal.domain;

import com.devmind.evaluation.internal.domain.DatasetValidator.DatasetInvalidException;
import com.devmind.evaluation.internal.domain.ImpactDataset.Case;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Checks an impact dataset before a run (M5 step 12), so a broken case fails loudly instead of scoring as a miss. That
 * the patch and failing-test files exist is checked by the runner, which knows the repository root.
 */
public final class ImpactDatasetValidator {

    private static final Pattern COMMIT = Pattern.compile("[0-9a-f]{40}");
    private static final Pattern ID = Pattern.compile("i[0-9]{2,3}");
    private static final Pattern KIND = Pattern.compile("[a-z][a-z0-9-]{0,39}");

    private ImpactDatasetValidator() {}

    /**
     * Checks {@code dataset}.
     *
     * @throws DatasetInvalidException listing every problem found, if there's any
     */
    public static void validate(ImpactDataset dataset) {
        List<String> problems = new ArrayList<>();
        if (dataset.datasetVersion() < 2) {
            problems.add("datasetVersion must be at least 2: version 1 has no headCommit");
        }
        if (isBlank(dataset.target())) {
            problems.add("target is missing");
        }
        boolean baseValid = dataset.baseRevision() != null
                && COMMIT.matcher(dataset.baseRevision()).matches();
        if (!baseValid) {
            problems.add("baseRevision must be a full lowercase commit SHA");
        }
        if (dataset.cases().isEmpty()) {
            problems.add("there are no cases");
        }
        Set<String> ids = new HashSet<>();
        Set<String> heads = new HashSet<>();
        for (Case item : dataset.cases()) {
            String id = item.id();
            if (id == null || !ID.matcher(id).matches()) {
                problems.add("a case id must look like i01: " + id);
                continue;
            }
            if (!ids.add(id)) {
                problems.add(id + ": duplicate id");
            }
            if (item.headCommit() == null || !COMMIT.matcher(item.headCommit()).matches()) {
                problems.add(id + ": headCommit must be a full lowercase commit SHA");
            } else if (item.headCommit().equals(dataset.baseRevision())) {
                problems.add(id + ": headCommit is the base revision");
            } else if (!heads.add(item.headCommit())) {
                problems.add(id + ": headCommit repeats another case's");
            }
            if (item.kind() == null || !KIND.matcher(item.kind()).matches()) {
                problems.add(id + ": kind must be lowercase words joined by dashes");
            }
            if (isBlank(item.patch())) {
                problems.add(id + ": patch is missing");
            }
            if (isBlank(item.failingTests())) {
                problems.add(id + ": failingTests is missing");
            }
            if (item.expectedChangedSymbols().isEmpty()) {
                problems.add(id + ": expectedChangedSymbols is empty");
            }
            if (item.expectedChangedSymbols().stream().anyMatch(ImpactDatasetValidator::isBlank)) {
                problems.add(id + ": an expected changed symbol is blank");
            }
        }
        if (!problems.isEmpty()) {
            throw new DatasetInvalidException(problems);
        }
    }

    @SuppressWarnings("NullAway") // bound from YAML: a missing value is null whatever the type says
    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
