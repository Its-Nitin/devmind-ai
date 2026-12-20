package com.devmind.impact.internal.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.devmind.indexing.RevisionSnapshotApi.RevisionSymbol;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * M5 step 5: every row of the changed-symbol table, on hand-built symbols and hunks. Line numbers are those of a file
 * {@code Owner.java} with a class on lines 1-20.
 */
class ChangedSymbolDetectorTest {

    private static final String PATH = "src/main/java/com/x/Owner.java";
    private static final SourceContents NO_CONTENTS = (side, path) -> {
        throw new AssertionError("no content needed");
    };

    @Test
    void marksOnlyTheMethodWhoseBodyChanged() {
        // Given: a line inside find() changed
        Symbols base = new Symbols();
        RevisionSymbol owner = base.type(PATH, "com.x.Owner", 1, 20);
        base.method(owner, "find(int)", 3, 6);
        base.method(owner, "save(com.x.Owner)", 8, 10);
        Symbols head = sameShape();

        // When
        List<ChangedSymbol> changed = detect(base, head, modified(new Hunk(4, 1, 4, 1)));

        // Then
        assertThat(changed)
                .extracting(ChangedSymbol::symbolKey, ChangedSymbol::changeType)
                .containsExactly(tuple("com.x.Owner#find(int)", ChangeType.MODIFIED));
    }

    @Test
    void marksAnAddedFieldAndItsType() {
        // Given: a field added at line 2
        Symbols base = new Symbols();
        RevisionSymbol owner = base.type(PATH, "com.x.Owner", 1, 19);
        base.method(owner, "find(int)", 2, 5);
        Symbols head = new Symbols();
        RevisionSymbol after = head.type(PATH, "com.x.Owner", 1, 20);
        head.field(after, "name", 2, 2);
        head.method(after, "find(int)", 3, 6);

        // When
        List<ChangedSymbol> changed = detect(base, head, modified(new Hunk(1, 0, 2, 1)));

        // Then
        assertThat(changed)
                .extracting(ChangedSymbol::symbolKey, ChangedSymbol::changeType)
                .containsExactly(
                        tuple("com.x.Owner", ChangeType.MODIFIED), tuple("com.x.Owner#name", ChangeType.ADDED));
    }

    @Test
    void marksARemovedMethodDeleted() {
        // Given: save() (lines 8-10) removed
        Symbols base = new Symbols();
        RevisionSymbol owner = base.type(PATH, "com.x.Owner", 1, 20);
        base.method(owner, "find(int)", 3, 6);
        base.method(owner, "save(com.x.Owner)", 8, 10);
        Symbols head = new Symbols();
        RevisionSymbol after = head.type(PATH, "com.x.Owner", 1, 17);
        head.method(after, "find(int)", 3, 6);

        // When
        List<ChangedSymbol> changed = detect(base, head, modified(new Hunk(8, 3, 7, 0)));

        // Then: the deletion leaves a gap between members, so the type changed too
        assertThat(changed)
                .extracting(ChangedSymbol::symbolKey, ChangedSymbol::changeType, change -> change.side())
                .containsExactly(
                        tuple("com.x.Owner", ChangeType.MODIFIED, Side.HEAD),
                        tuple("com.x.Owner#save(com.x.Owner)", ChangeType.DELETED, Side.BASE));
    }

    @Test
    void pairsAParameterTypeChangeAsASignatureChange() {
        // Given: find(int) became find(long), and an untouched overload find(java.lang.String)
        Symbols base = new Symbols();
        RevisionSymbol owner = base.type(PATH, "com.x.Owner", 1, 20);
        RevisionSymbol before = base.method(owner, "find(int)", 3, 6);
        base.method(owner, "find(java.lang.String)", 8, 10);
        Symbols head = new Symbols();
        RevisionSymbol after = head.type(PATH, "com.x.Owner", 1, 20);
        head.method(after, "find(long)", 3, 6);
        head.method(after, "find(java.lang.String)", 8, 10);

        // When
        List<ChangedSymbol> changed = detect(base, head, modified(new Hunk(3, 1, 3, 1)));

        // Then
        assertThat(changed).singleElement().satisfies(change -> {
            assertThat(change.symbolKey()).isEqualTo("com.x.Owner#find(long)");
            assertThat(change.changeType()).isEqualTo(ChangeType.SIGNATURE_CHANGED);
            assertThat(change.base()).isEqualTo(before);
            assertThat(change.describe()).contains("was com.x.Owner#find(int)");
        });
    }

    @Test
    void marksTheMemberAroundAPureDeletion() {
        // Given: a line removed inside find() (base 4-6 → head 4-5), the gap after head line 4
        Symbols base = new Symbols();
        RevisionSymbol owner = base.type(PATH, "com.x.Owner", 1, 20);
        base.method(owner, "find(int)", 3, 7);
        Symbols head = new Symbols();
        RevisionSymbol after = head.type(PATH, "com.x.Owner", 1, 19);
        head.method(after, "find(int)", 3, 6);

        // When
        List<ChangedSymbol> changed = detect(base, head, modified(new Hunk(5, 1, 4, 0)));

        // Then
        assertThat(changed)
                .extracting(ChangedSymbol::symbolKey, ChangedSymbol::changeType)
                .containsExactly(tuple("com.x.Owner#find(int)", ChangeType.MODIFIED));
    }

    @Test
    void marksTheTypeForALineOutsideItsMembers() {
        // Given: the class header (line 1) changed
        Symbols base = new Symbols();
        RevisionSymbol owner = base.type(PATH, "com.x.Owner", 1, 20);
        base.method(owner, "find(int)", 3, 6);
        Symbols head = new Symbols();
        RevisionSymbol after = head.type(PATH, "com.x.Owner", 1, 20);
        head.method(after, "find(int)", 3, 6);

        // When
        List<ChangedSymbol> changed = detect(base, head, modified(new Hunk(1, 1, 1, 1)));

        // Then
        assertThat(changed)
                .extracting(ChangedSymbol::symbolKey, ChangedSymbol::changeType)
                .containsExactly(tuple("com.x.Owner", ChangeType.MODIFIED));
    }

    @Test
    void findsNothingForAFileRenamedWithoutChanges() {
        // Given: the same symbols under a new path, same text
        Symbols base = new Symbols();
        RevisionSymbol owner = base.type("old/Owner.java", "com.x.Owner", 1, 3);
        base.method(owner, "find(int)", 2, 2);
        Symbols head = new Symbols();
        RevisionSymbol after = head.type("new/Owner.java", "com.x.Owner", 1, 3);
        head.method(after, "find(int)", 2, 2);
        String text = "class Owner {\n  int find(int id) { return id; }\n}\n";
        Map<String, String> contents = Map.of("BASE:old/Owner.java", text, "HEAD:new/Owner.java", text);

        // When
        List<ChangedSymbol> changed = ChangedSymbolDetector.detect(
                base.table(),
                head.table(),
                List.of(new FileChange("new/Owner.java", FileChange.Kind.RENAMED, "old/Owner.java", List.of())),
                Symbols.contents(contents));

        // Then
        assertThat(changed).isEmpty();
    }

    @Test
    void matchesSymbolsByKeyAcrossARenameWithEdits() {
        // Given: moved and find() edited; save() and the class's own lines unchanged
        Symbols base = new Symbols();
        RevisionSymbol owner = base.type("old/Owner.java", "com.x.Owner", 1, 4);
        base.method(owner, "find(int)", 2, 2);
        base.method(owner, "save(com.x.Owner)", 3, 3);
        Symbols head = new Symbols();
        RevisionSymbol after = head.type("new/Owner.java", "com.x.Owner", 1, 4);
        head.method(after, "find(int)", 2, 2);
        head.method(after, "save(com.x.Owner)", 3, 3);
        Map<String, String> contents = Map.of(
                "BASE:old/Owner.java", "class Owner {\n  int find(int id) { return id; }\n  void save(Owner o) {}\n}\n",
                "HEAD:new/Owner.java",
                        "class Owner {\n  int find(int id) { return -id; }\n  void save(Owner o) {}\n}\n");

        // When
        List<ChangedSymbol> changed = ChangedSymbolDetector.detect(
                base.table(),
                head.table(),
                List.of(
                        new FileChange("new/Owner.java", FileChange.Kind.ADDED, null, List.of()),
                        new FileChange("old/Owner.java", FileChange.Kind.DELETED, null, List.of())),
                Symbols.contents(contents));

        // Then
        assertThat(changed)
                .extracting(ChangedSymbol::symbolKey, ChangedSymbol::changeType)
                .containsExactly(tuple("com.x.Owner#find(int)", ChangeType.MODIFIED));
    }

    @Test
    void listsEveryMemberOfAnAddedTypeAsAddedAndLeavesNoTypeToMark() {
        // Given
        Symbols base = new Symbols();
        Symbols head = new Symbols();
        RevisionSymbol vet = head.type("Vet.java", "com.x.Vet", 1, 5);
        head.method(vet, "name()", 2, 4);

        // When
        List<ChangedSymbol> changed = ChangedSymbolDetector.detect(
                base.table(),
                head.table(),
                List.of(new FileChange("Vet.java", FileChange.Kind.ADDED, null, List.of())),
                NO_CONTENTS);

        // Then
        assertThat(changed)
                .extracting(ChangedSymbol::symbolKey, ChangedSymbol::changeType)
                .containsExactly(tuple("com.x.Vet", ChangeType.ADDED), tuple("com.x.Vet#name()", ChangeType.ADDED));
    }

    private static Symbols sameShape() {
        Symbols head = new Symbols();
        RevisionSymbol owner = head.type(PATH, "com.x.Owner", 1, 20);
        head.method(owner, "find(int)", 3, 6);
        head.method(owner, "save(com.x.Owner)", 8, 10);
        return head;
    }

    private static List<FileChange> modified(Hunk... hunks) {
        return List.of(new FileChange(PATH, FileChange.Kind.MODIFIED, null, List.of(hunks)));
    }

    private static List<ChangedSymbol> detect(Symbols base, Symbols head, List<FileChange> changes) {
        return ChangedSymbolDetector.detect(base.table(), head.table(), changes, NO_CONTENTS);
    }
}
