package com.devmind.impact.internal.domain;

import com.devmind.indexing.RevisionSnapshotApi.RevisionFile;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.eclipse.jgit.diff.DiffAlgorithm;
import org.eclipse.jgit.diff.DiffAlgorithm.SupportedAlgorithm;
import org.eclipse.jgit.diff.Edit;
import org.eclipse.jgit.diff.RawText;
import org.eclipse.jgit.diff.RawTextComparator;

/**
 * Compares two indexed revisions file by file, from their stored blobs (M5 step 5, owner decision 2026-12-15): there's
 * no Git repository at analysis time. Paths are joined on name; the same blob means the same content, so only paths
 * with another blob are diffed line by line.
 */
public final class BlobDiff {

    private static final DiffAlgorithm HISTOGRAM = DiffAlgorithm.getAlgorithm(SupportedAlgorithm.HISTOGRAM);

    private BlobDiff() {}

    /**
     * Returns the paths that differ, by path. A deleted path and an added path with the same blob are one {@link
     * FileChange.Kind#RENAMED} change; a rename with edits stays a deletion plus an addition.
     *
     * @param contents read only for {@link FileChange.Kind#MODIFIED} paths
     */
    public static List<FileChange> compare(List<RevisionFile> base, List<RevisionFile> head, SourceContents contents) {
        Map<String, Long> baseBlobs = blobs(base);
        Map<String, Long> headBlobs = blobs(head);
        List<FileChange> changes = new ArrayList<>();
        Map<Long, Deque<String>> deletedByBlob = new HashMap<>();
        baseBlobs.forEach((path, blob) -> {
            if (!headBlobs.containsKey(path)) {
                deletedByBlob.computeIfAbsent(blob, key -> new ArrayDeque<>()).add(path);
            }
        });
        Set<String> renamedFrom = new HashSet<>();
        headBlobs.forEach((path, blob) -> {
            Long baseBlob = baseBlobs.get(path);
            if (baseBlob == null) {
                Deque<String> sources = deletedByBlob.get(blob);
                String source = sources == null ? null : sources.poll();
                if (source == null) {
                    changes.add(new FileChange(path, FileChange.Kind.ADDED, null, List.of()));
                } else {
                    renamedFrom.add(source);
                    changes.add(new FileChange(path, FileChange.Kind.RENAMED, source, List.of()));
                }
            } else if (!baseBlob.equals(blob)) {
                changes.add(new FileChange(
                        path,
                        FileChange.Kind.MODIFIED,
                        null,
                        lines(contents.read(Side.BASE, path), contents.read(Side.HEAD, path))));
            }
        });
        baseBlobs.keySet().stream()
                .filter(path -> !headBlobs.containsKey(path) && !renamedFrom.contains(path))
                .forEach(path -> changes.add(new FileChange(path, FileChange.Kind.DELETED, null, List.of())));
        changes.sort(Comparator.comparing(FileChange::path));
        return changes;
    }

    /** Returns the line edits that turn {@code base} into {@code head} (histogram diff, no context lines). */
    public static List<Hunk> lines(String base, String head) {
        RawText a = new RawText(base.getBytes(StandardCharsets.UTF_8));
        RawText b = new RawText(head.getBytes(StandardCharsets.UTF_8));
        List<Hunk> hunks = new ArrayList<>();
        for (Edit edit : HISTOGRAM.diff(RawTextComparator.DEFAULT, a, b)) {
            hunks.add(new Hunk(
                    start(edit.getBeginA(), edit.getLengthA()),
                    edit.getLengthA(),
                    start(edit.getBeginB(), edit.getLengthB()),
                    edit.getLengthB()));
        }
        return hunks;
    }

    /** JGit's 0-based begin → a 1-based first line, or the line before the gap for an empty side. */
    private static int start(int begin, int length) {
        return length == 0 ? begin : begin + 1;
    }

    private static Map<String, Long> blobs(List<RevisionFile> files) {
        return files.stream()
                .collect(Collectors.toMap(
                        RevisionFile::path, RevisionFile::blobId, (first, second) -> first, TreeMap::new));
    }
}
