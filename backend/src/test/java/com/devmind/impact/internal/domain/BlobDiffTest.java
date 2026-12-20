package com.devmind.impact.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.indexing.RevisionSnapshotApi.RevisionFile;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** M5 step 5: path comparison by blob, and line edits in unified-diff terms. */
class BlobDiffTest {

    @Test
    void classifiesPathsByBlobAndDiffsOnlyModifiedOnes() {
        // Given
        List<RevisionFile> base = List.of(
                new RevisionFile("Same.java", 1),
                new RevisionFile("Edited.java", 2),
                new RevisionFile("Gone.java", 3),
                new RevisionFile("old/Moved.java", 4),
                new RevisionFile("old/MovedAndEdited.java", 5));
        List<RevisionFile> head = List.of(
                new RevisionFile("Same.java", 1),
                new RevisionFile("Edited.java", 12),
                new RevisionFile("New.java", 13),
                new RevisionFile("new/Moved.java", 4),
                new RevisionFile("new/MovedAndEdited.java", 15));
        Map<String, String> contents = Map.of("BASE:Edited.java", "a\nb\n", "HEAD:Edited.java", "a\nc\n");

        // When
        List<FileChange> changes = BlobDiff.compare(base, head, Symbols.contents(contents));

        // Then: a rename keeps no edits; a rename with edits is a deletion plus an addition
        assertThat(changes)
                .extracting(FileChange::path, FileChange::kind, FileChange::previousPath)
                .containsExactly(
                        tuple("Edited.java", FileChange.Kind.MODIFIED, null),
                        tuple("Gone.java", FileChange.Kind.DELETED, null),
                        tuple("New.java", FileChange.Kind.ADDED, null),
                        tuple("new/Moved.java", FileChange.Kind.RENAMED, "old/Moved.java"),
                        tuple("new/MovedAndEdited.java", FileChange.Kind.ADDED, null),
                        tuple("old/MovedAndEdited.java", FileChange.Kind.DELETED, null));
        assertThat(changes.getFirst().hunks()).containsExactly(new Hunk(2, 1, 2, 1));
    }

    @Test
    void reportsLineEditsWithOneBasedStartsAndTheLineBeforeAGap() {
        // Given: line 2 replaced, line 4 removed, a line added after line 6 (head numbering)
        String base = "1\n2\n3\n4\n5\n6\n";
        String head = "1\ntwo\n3\n5\n6\n7\n";

        // When
        List<Hunk> hunks = BlobDiff.lines(base, head);

        // Then
        assertThat(hunks)
                .containsExactly(
                        new Hunk(2, 1, 2, 1), // replaced
                        new Hunk(4, 1, 3, 0), // removed: the gap follows head line 3
                        new Hunk(6, 0, 6, 1)); // added after base line 6
        assertThat(hunks.get(1).deletionOnly()).isTrue();
        assertThat(hunks.get(2).headEnd()).isEqualTo(6);
    }

    @Test
    void findsNoEditsBetweenEqualContents() {
        assertThat(BlobDiff.lines("a\nb\n", "a\nb\n")).isEmpty();
    }
}
