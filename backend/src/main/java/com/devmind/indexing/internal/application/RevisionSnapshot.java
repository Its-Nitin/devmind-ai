package com.devmind.indexing.internal.application;

import com.devmind.indexing.RevisionSnapshotApi;
import com.devmind.indexing.internal.persistence.SnapshotQueries;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link RevisionSnapshotApi} for impact analysis (M5 step 5). A READY revision doesn't change, so each read can be
 * its own short transaction.
 */
@Service
class RevisionSnapshot implements RevisionSnapshotApi {

    private final SnapshotQueries queries;

    RevisionSnapshot(SnapshotQueries queries) {
        this.queries = queries;
    }

    @Override
    @Transactional(readOnly = true)
    public List<RevisionFile> files(long revisionId) {
        return queries.files(revisionId);
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<String> content(long revisionId, String path) {
        return queries.content(revisionId, path);
    }

    @Override
    @Transactional(readOnly = true)
    public List<RevisionSymbol> symbols(long revisionId) {
        return queries.symbols(revisionId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<UnresolvedEdge> unresolvedEdges(long revisionId) {
        return queries.unresolvedEdges(revisionId);
    }

    @Override
    @Transactional(readOnly = true)
    public Map<String, Integer> exclusions(long revisionId) {
        return queries.exclusions(revisionId);
    }
}
