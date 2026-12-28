# M5 — Dependency Graph & Change Impact: Step-by-step Plan

| | |
|---|---|
| Milestone | M5 (see [PLAN.md §5](../PLAN.md#5-milestones)) |
| Budget | 22–30 hours, the largest milestone. Watch the cut lines. |
| Prerequisite | `m4` tagged ✔ (2026-12-15); the mutation trial from M0 step 3.4 confirmed that tests fail on seeded changes ✔ (devlog, M0) |
| Goal | From a base…head diff, deterministically compute changed symbols, impacted symbols and tests to run. Add LLM-explained risks that are clearly labelled `VERIFIED` vs `INFERRED`. Measure test-recommendation recall against tests that actually fail. |
| Key decisions applied | [ADR-0004](../adr/0004-java-parsing-javaparser.md) provenance · [ADR-0011](../adr/0011-evaluation-as-code.md) mutation ground truth · [architecture §9](../architecture.md#9-pipeline-c--change-impact) |
| Cut first if behind | the step 11 graph visualization → a plain list of paths ([PLAN §6](../PLAN.md#6-cut-lines-if-behind-schedule-cut-in-this-order)) |

**Revised 2026-12-15, before step 1** (this plan dates from M0). Owner decisions:
1. **The diff comes from the indexed blobs, not from a git repo** (step 5). DevMind keeps no repository after indexing, so base and head are compared through `revision_file` and the stored LF-normalized contents. [Architecture §9](../architecture.md#9-pipeline-c--change-impact) is amended to match.
2. **An analysis requires both revisions READY** (steps 5 and 9). `POST /analyses` answers 409 otherwise. The job doesn't index or wait for indexing.
3. **`qa-answer.v2` adds only the `via` labels** (step 4), so Experiment B measures one change. The prompt problems found in the M4 baseline (`qa-baseline.md`) wait for a later prompt version, outside M5.

Corrections from the code as built: migrations are `V10`/`V11` (`V9` is `evaluation_run_qa_mode`); the type solver uses the JDK only, as ADR-0004 says; the eval flag is `--devmind.evaluation.mode=impact`; there's no `RevisionSnapshotView` type. Also see the PetClinic-specific pitfalls at the end: MockMvc tests, abstract test bases and generated `*Api` interfaces.

---

## Progress tracker

| # | Step | PR | Time | Done |
|---|---|---|---|---|
| 1 | Edge schema + `EdgeResolver` with SymbolSolver | `feat/indexing-edges` | 4–5 h | ☐ |
| 2 | Interface→implementation and override edges | `feat/indexing-edges-impl` | 1–2 h | ☑ |
| 3 | Bounded traversal (recursive CTE) + neighbors API | `feat/graph-traversal` | 2–3 h | ☐ |
| 4 | Enable graph expansion in retrieval + Experiment B | `eval/experiment-b` | 2 h | ☐ |
| 5 | Diff → hunks → changed symbols | `feat/impact-diff` | 3 h | ☑ |
| 6 | Impact traversal + test recommendation | `feat/impact-tests` | 2–3 h | ☑ |
| 7 | Deterministic (VERIFIED) findings | `feat/impact-verified-findings` | 1–2 h | ☑ |
| 8 | LLM (INFERRED) findings: prompt, validation, dedup | `feat/impact-inferred-findings` | 2–3 h | ☑ |
| 9 | Analysis schema, job handler, endpoints | `feat/impact-api` | 2 h | ☑ |
| 10 | Mutation ground truth (patches + recorder) | `eval/impact-ground-truth` | 2–3 h | ☑ |
| 11 | UI: analysis form, report, impact graph | `feat/fe-impact` | 3–4 h | ☑ |
| 12 | Impact evaluation run + close out | `eval/impact-baseline` | 1–2 h | ☐ |

---

## Step 1 — Edges with SymbolSolver (4–5 h) · `indexing`

### 1.1 Schema · `V10__symbol_edge.sql`
Edges are per revision, while symbols are per blob (ADR-0003). The same `code_symbol` row can be the source of different edges in different revisions, so every edge read filters on `revision_id` (DB-7).
```sql
CREATE TABLE symbol_edge (
  id               bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  revision_id      bigint NOT NULL REFERENCES repository_revision(id) ON DELETE CASCADE,
  source_symbol_id bigint NOT NULL REFERENCES code_symbol(id) ON DELETE CASCADE,
  target_symbol_id bigint REFERENCES code_symbol(id) ON DELETE CASCADE,
  target_ref       text,                       -- textual target when unresolved / external
  relation         text NOT NULL CHECK (relation IN ('CALLS','IMPORTS','EXTENDS','IMPLEMENTS','OVERRIDES','REFERENCES','HTTP_CALLS')),
  provenance       text NOT NULL CHECK (provenance IN ('STATIC_RESOLVED','STATIC_NAME_MATCH','HEURISTIC','LLM_INFERRED')),
  line             int NOT NULL CHECK (line >= 1),  -- 1-based line of the usage (NOT NULL since step 1)
  CHECK (target_symbol_id IS NOT NULL OR target_ref IS NOT NULL)
);
CREATE INDEX symbol_edge_src_idx ON symbol_edge (revision_id, source_symbol_id);
CREATE INDEX symbol_edge_tgt_idx ON symbol_edge (revision_id, target_symbol_id);
CREATE INDEX symbol_edge_source_fk_idx ON symbol_edge (source_symbol_id);
CREATE INDEX symbol_edge_target_fk_idx ON symbol_edge (target_symbol_id);
```

### 1.2 Port
```java
public interface EdgeResolver {                                   // indexing SPI
  String version();                                               // "edges-1"; joins index_config_hash
  EdgeResolution resolve(RevisionSources sources);                // whole-revision input (ADR-0003)
}
```
`RevisionSources` is new in this step: the revision's Java files as (path, blob content) plus its `symbol_key → symbol_id` map. It's built from the indexing tables after the symbol phase.

**`version()` joins `index_config_hash`.** Every revision indexed before M5 gets a new revision row on its next index. Blobs, symbols, chunks and embeddings are reused, so it costs only the edge phase. Record the old and new hash for PetClinic `5180cc9` in the devlog. Retrieval doesn't read edges until step 4, so a dev retrieval run on the new row should give the M3 numbers exactly. Run one to prove it.

### 1.3 `JavaSymbolSolverEdgeResolver`
1. **Type solver** per revision:
   - `CombinedTypeSolver(new ReflectionTypeSolver(true), new JavaParserTypeSolver(<temp dir of source roots>))`. Use `true`, JDK only, as ADR-0004 says. `false` would resolve Spring and other types against **DevMind's own classpath**, so the edges would depend on DevMind's dependency versions;
   - plus a `JarTypeSolver` per JAR when `devmind.indexing.dependency-jars-dir` is configured (optional; record whether it was used in stats).
2. **Source roots:** materialize the revision's Java blobs into a per-job temp dir laid out by path (it's read-only input, deleted after). Detect source roots as the directories above the package path (`…/src/main/java`, `…/src/test/java`).
3. Re-parse each Java blob with the symbol-solver-configured parser, **only for edge resolution**. Declarations stay those from M2.
4. **Extract** (with source symbol = the enclosing method/constructor, or the type for type-level usages):

   | AST node | Relation | Resolve via |
   |---|---|---|
   | `MethodCallExpr` | `CALLS` | `call.resolve()` → `ResolvedMethodDeclaration.getQualifiedSignature()` |
   | `ObjectCreationExpr` | `CALLS` (to the constructor) | `resolve()` |
   | `ClassOrInterfaceType` in fields, params, returns, locals | `REFERENCES` | `resolve()` → the type's qualified name |
   | `ImportDeclaration` | `IMPORTS` (type → type) | name match within the revision |
   | `extends` / `implements` clauses | `EXTENDS` / `IMPLEMENTS` | `resolve()` |
   | `MethodReferenceExpr` | `CALLS` | `resolve()` where supported; otherwise name match |
5. **Map the resolved signature → `code_symbol`:** convert `ResolvedMethodDeclaration` to the same `symbol_key` format as M2 (qualified name + erased simple param types), then look it up in this revision's `symbol_key → symbol_id` map. Use **one map per revision**, built once.
6. **Resolution failure** (`UnsolvedSymbolException`, `UnsupportedOperationException`, `RuntimeException` from the solver) → fall back to a **name match**: method name + argument count among this revision's methods.
   - exactly one candidate → edge with `STATIC_NAME_MATCH`;
   - several or none → **no `target_symbol_id`**, `target_ref = "<name>/<argc>"`, counted as unresolved.
7. **Targets outside the repo** (JDK, Spring) → keep `target_ref = qualified signature`, `target_symbol_id = null`, `STATIC_RESOLVED`. These are useful as "uses Spring Security X" signals, and never traversed.
8. **Stats:** `callSites`, `resolved`, `nameMatched`, `unresolved`, `external`, `resolutionRate = (resolved + nameMatched-in-repo) / in-repo call sites`.
9. **Limits:** a per-file resolution timeout (some generic chains are slow); on timeout, fall back to the name match for that file and count it.
10. **Batch insert** edges (DB-8). Edges are **always recomputed per revision**: delete the revision's edges, then insert, all in the edge phase.

Fixture tests, extended from the M2 golden fixtures with a small multi-file fixture project:
- a direct call;
- a call through a field of interface type;
- an overloaded call resolved by argument type;
- a static call;
- a constructor call;
- a method reference;
- a call to a JDK method (external);
- a deliberately unresolvable call (name match);
- an ambiguous overload by name (unresolved).

Assert relation, provenance and target for each.

**Done when:** PetClinic edges are indexed and `resolutionRate` is recorded in the devlog. If it's below ~70%, try the JAR solver with `mvn dependency:copy-dependencies` output from the target, and record both numbers ([ADR-0004](../adr/0004-java-parsing-javaparser.md) "revisit when").

## Step 2 — Interface→implementation and overrides (1–2 h)

1. **`OVERRIDES` edges:** for each method in a class, if the class `IMPLEMENTS`/`EXTENDS` (transitively) a type that declares a method with the same name and erased parameter types, add `impl#method --OVERRIDES--> iface#method` (`STATIC_RESOLVED` when both sides are in-repo and resolved).
2. **Interface dispatch:** Spring injects interfaces, so callers hit `OwnerService#findById` and never `ClinicServiceImpl#findById`. The traversal (step 3) treats `OVERRIDES` as linking callers of the interface method to the implementation, and the reverse. Store no extra edges; traversal handles it.
3. **Multiple implementations:** all are linked, and `provenance = HEURISTIC` when the interface has more than one implementation (the runtime bean is unknown, [ADR-0004](../adr/0004-java-parsing-javaparser.md)).
4. **Tests:** single impl → `STATIC_RESOLVED` override; two impls → both `HEURISTIC`; abstract class + subclass.

**Done when:** "who calls `ClinicServiceImpl#findOwnerById`" (or the real name) reaches the controller through the interface.

## Step 3 — Bounded traversal + neighbors API (2–3 h)

`GraphQueries.traverse(revisionId, seedSymbolIds, direction, relations, maxDepth, maxFanOut, maxNodes)`, using a recursive CTE with LATERAL fan-out limiting and the `CYCLE` clause (DB-9).

Example for **reverse** traversal, finding who depends on the seeds:
```sql
WITH RECURSIVE walk(symbol_id, depth, via_edge_id, via_relation) AS (
    SELECT s, 0, NULL::bigint, NULL::text FROM unnest(:seedIds::bigint[]) AS s
  UNION ALL
    SELECT nxt.symbol_id, w.depth + 1, nxt.edge_id, nxt.relation
    FROM walk w
    CROSS JOIN LATERAL (
        SELECT e.source_symbol_id AS symbol_id, e.id AS edge_id, e.relation
        FROM symbol_edge e
        WHERE e.revision_id = :revisionId
          AND e.target_symbol_id = w.symbol_id
          AND e.relation = ANY(:relations)
          AND e.provenance = ANY(:provenances)           -- never LLM_INFERRED by default
        ORDER BY e.id
        LIMIT :maxFanOut + 1                             -- +1 lets Java detect truncation
    ) nxt
    WHERE w.depth < :maxDepth
) CYCLE symbol_id SET is_cycle USING cycle_path
SELECT DISTINCT ON (symbol_id) symbol_id, depth, via_edge_id, via_relation, cycle_path
FROM walk
WHERE NOT is_cycle
ORDER BY symbol_id, depth
LIMIT :maxNodes + 1;
```
- **Override hops:** include `OVERRIDES` in `relations`, and add a mirrored branch in the LATERAL (`e.source_symbol_id = w.symbol_id AND e.relation = 'OVERRIDES'` → `e.target_symbol_id`). An interface-method seed then also reaches its implementations, and the reverse. Alternatively, precompute "dispatch groups" in Java and seed with the whole group. Pick one and test it.
- **Truncation:**
  - if a node's fan-out query returned `maxFanOut + 1` rows → mark that node `truncated`. Detect this with a follow-up count query for the frontier, or by counting in Java;
  - if total rows = `maxNodes + 1` → mark the traversal `truncated`.

  Both become **unknowns** in reports ([architecture §9](../architecture.md#9-pipeline-c--change-impact)).
- **Paths:** reconstruct a "why" path per node from `cycle_path` (the array of visited symbol IDs) for display and test rationale.
- **Defaults** (`devmind.impact.traversal`): depth 3, fan-out 50, nodes 500, relations `CALLS, REFERENCES, OVERRIDES`, provenances `STATIC_RESOLVED, STATIC_NAME_MATCH, HEURISTIC`.

**Neighbors API:** `GET /api/projects/{projectId}/revisions/{sha}/symbols/{symbolId}/neighbors?direction=in|out&relation=&depth=1..3`, owner-scoped and in the authz matrix.

Tests:
- A linear chain respects depth.
- A cycle terminates.
- Fan-out truncation is detected.
- Node limit truncation is detected.
- An interface hop.
- `LLM_INFERRED` edges are excluded by default (AI-12).
- Revision isolation: edges from another revision are never followed.

**Done when:** the traversal tests pass, and the neighbors endpoint works for PetClinic symbols.

**As built (2026-12-20):**
- The traversal lives in **`indexing`** (`SymbolGraph` + `GraphQueries`), not in `impact`. The edges are `indexing`'s tables, and step 4 needs the traversal in `retrieval`, which can't depend on `impact`. It's module-internal for now. Steps 4 and 6 will need a public entry point, so its shape is decided then (architecture §3.2 amended).
- Override hops use the **mirrored branch**: `OVERRIDES` is followed both ways in either direction, but **never twice in a row**. Otherwise an implementation would reach its sibling implementations through the interface. Overrides edges already point at every supertype transitively (step 2), so no chain is lost.
- Each symbol is listed once, by its shortest path (ties go to the lowest edge IDs). The fan-out counts **distinct neighbors**, not edges, so several call sites of the same caller count once.
- There's one extra bound, **`max-rows`** (20,000). The walk keeps every path, and an outer `LIMIT` stops Postgres from pulling rows once it's reached. Breadth-first evaluation means the deepest rows are cut first.
- Config is `devmind.indexing.graph.*`, not `devmind.impact.traversal`. The query parameter is `direction=IN|OUT`, uppercase like `kind=` (API-9). The response is bounded with `truncated` instead of paginated, like the directory listing.
- **Still open** (needs the owner's stack): call the endpoint on PetClinic `5180cc9` once it's indexed under `edges-2`.

## Step 4 — Graph expansion in retrieval + Experiment B (2 h)

1. Implement the expansion that was a no-op in M3: for the top `seeds` (5) fused items that map to a method symbol, add their depth-1 neighbors (callers and callees via `CALLS`/`OVERRIDES`).
   - Map neighbor symbols → their member chunks.
   - Mark each one `via = "CALLS(E2)"` or `"CALLED_BY(E2)"`.
   - Insert them **after their seed** in packing order, within the token budget.
2. Show the `via` label in the prompt evidence attributes (`via="CALLED_BY E2"`), so the model sees how the pieces relate. This makes a new prompt version, **`qa-answer.v2`** (AI-1). Keep v1. **v2 is v1 plus the `via` attribute and one system-prompt sentence explaining it, nothing else** (owner decision, 2026-12-15).
   - The `hybrid` side of the experiment replays from the M4 response cache, as long as the retrieved evidence is unchanged. Only `hybrid-graph` needs new model calls, about 2 h on CPU for the dev split.
3. **Experiment B** on the dev split, focused on the `cross_file_trace` and `dependency_callers` categories (and also reported overall):
   - `hybrid` (expansion off, `qa-answer.v1`) vs `hybrid-graph` (expansion on, `qa-answer.v2`);
   - retrieval metrics (Full-recall@10 matters most here) **and** QA metrics (manual review of the changed answers only).
4. Write `evaluation/reports/experiment-b.md`. Record whether expansion added irrelevant context: count the expansion items cited vs not cited.
5. Set the default `graph-expansion.enabled` according to the result, and say why in the report.

**Done when:** `experiment-b.md` is committed and the default chosen.

**As built (2026-12-20, code only; the experiment is the owner's run):**
- **Owner decisions, 2026-12-20:** a general public **`SymbolGraphApi`** in `indexing` (`traverse(revisionId, seeds, direction, relations, depth)` returning nodes with their seed and hops; `EdgeRelation`, `EdgeProvenance` and `GraphDirection` moved to the public package), which step 6 reuses. `Evidence` gets a nullable **`via`** (`Via(relation, evidenceId)`), and `RetrievalConfig` gets a **`graphExpansion {enabled, seeds, maxPerSeed}`** block, which reports record.
- Seeds are the methods and constructors among the top `seeds` (5) fused items. Each one adds up to `maxPerSeed` (3) neighbors, callers before callees, through `CALLS` and `OVERRIDES` at depth 1. A neighbor's first chunk goes right after its seed, unless an item already covers it or the seed wasn't packed. Expansion items **count against `finalK` and the budget**, so they can push out lower fused items. That trade-off is what the experiment measures.
- The labels are `CALLS`, `CALLED_BY`, `OVERRIDES` and `OVERRIDDEN_BY` plus the seed's ID, e.g. `via="CALLED_BY E2"`.
- **The prompt version follows the config:** `qa-answer.v2` when expansion is on, v1 when it's off. v1 renders byte for byte as before (the snapshot test passes), so the `hybrid` side replays from the M4 cache.
- Default: `devmind.retrieval.graph-expansion.enabled: false` until the experiment decides.
- **Metric caveat for the run:** Recall@k, Full recall@10 and MRR rank the *fused candidates*, which expansion doesn't change. Only the report's **"In evidence"** column (expected items found in the packed evidence) and the QA metrics can move. Experiment B should compare those. Whether to add a "full in evidence" metric is an open question for the owner, before the run.
- **Run (owner):** same as the M4 QA eval with `--devmind.evaluation.mode=qa --devmind.evaluation.split=dev`. `hybrid` is the current defaults (`--devmind.evaluation.config-name=hybrid-qa`, cache replay). `hybrid-graph` adds `--devmind.retrieval.graph-expansion.enabled=true --devmind.evaluation.config-name=hybrid-graph-qa` (new model calls, about 2 h). Add a retrieval-mode run per config for the "In evidence" numbers.

## Step 5 — Diff → changed symbols (3 h) · `impact` module

1. **Revisions:** an analysis needs both base and head READY, in the same project. `ImpactApi.startAnalysis` refuses otherwise (409 `revision-not-ready`, or 404 for a ref the project doesn't have). It never starts indexing (owner decision, 2026-12-15).
2. **Diff from the indexed blobs** (`BlobDiff`, in `impact.internal`, owner decision 2026-12-15). There's no git repository at analysis time.
   - **Changed paths:** join base and head `revision_file` on `path`. Same `file_blob_id` → unchanged. Base only → `DELETED`. Head only → `ADDED`. Different blob → `MODIFIED`.
   - **Renames:** a deleted path and an added path with the **same blob** are a rename with no content change, which yields no symbol change. A rename with edits shows up as delete + add. Symbols still match by `symbol_key` (row 6), because the key doesn't contain the path.
   - **Line edits** for `MODIFIED` paths: JGit `HistogramDiff` over `RawText` of the two stored contents → `EditList`. Each `Edit` has 0-based, end-exclusive `beginA/endA` (base) and `beginB/endB` (head). Convert to 1-based inclusive ranges.
   - The contents are the stored LF-normalized, redacted blobs, so line numbers match symbol ranges exactly, and CRLF-only changes produce nothing. Two files differing only in line endings have the same blob.
   - **Not visible:** paths excluded at ingestion (filters, size, binary) exist in neither revision's `revision_file`. Report the two revisions' exclusion counts from their stats as an unknown ("N files excluded from indexing were not compared"), never as "no change".
4. **`ChangedSymbolDetector`** (pure logic, unit-tested on hand-built inputs):

   | Case | Rule | `change_type` |
   |---|---|---|
   | Head symbol range intersects an added or modified head line range | the symbol (and its enclosing type) is changed. Prefer the **innermost** member; the type is changed only if a line outside members changed. | `MODIFIED` |
   | `symbol_key` exists in head, not in base | | `ADDED` |
   | `symbol_key` exists in base, not in head, and no head symbol with the same parent + name | | `DELETED` |
   | Same parent + name, different `symbol_key` (parameter types changed) | | `SIGNATURE_CHANGED` |
   | Pure deletion hunk (`endB == beginB`) inside a head member | the member containing that position is `MODIFIED` | `MODIFIED` |
   | Renamed file (`DiffEntry.RENAME`) | match symbols by `symbol_key` across old and new paths. A moved symbol with an identical body hash is unchanged. | — |
5. **Tests:**
   - method body change → `MODIFIED` method only;
   - field added → `ADDED` field + `MODIFIED` type;
   - method removed → `DELETED`;
   - parameter type changed → `SIGNATURE_CHANGED`;
   - file renamed without changes → nothing;
   - file renamed and edited → symbols matched by `symbol_key`, only the edited member `MODIFIED`;
   - base or head not READY → refused before any diff.

**Done when:** every row has a test. The `ChangedSymbolDetector` rows use hand-built inputs; `BlobDiff` uses two fixture revisions indexed through the normal pipeline.

**As built (2026-12-20):**
- **Owner decisions, 2026-12-20:**
  - Indexing gets a public **`RevisionSnapshotApi`**: `files`, `content`, `symbols`, `unresolvedEdges` and `exclusions` of one revision, with the records `RevisionFile`, `RevisionSymbol` and `UnresolvedEdge`. It does no access check and reads only the revision it's given (DB-7).
  - Steps 5–7 are an internal **`ChangeAnalyzer.analyze(projectId, baseRef, headRef)`** that returns an in-memory `ChangeReport`. The public `ImpactApi`, the job and persistence wait for step 9.
- Both revisions resolve through `IndexingApi.readyRevision`: 404 `revision-not-found`, 409 `revision-not-ready`/`-ambiguous`/`-outdated`. Nothing is read before both resolve (`ChangeAnalyzerRefusalTest`).
- `BlobDiff` (domain, pure) works in unified-diff terms: `Hunk(baseStart, baseCount, headStart, headCount)`. An empty side's start is the line *after which* the edit happened. Paths are sorted in byte order (`COLLATE "C"` in the queries), not in the database's locale order.
- `ChangedSymbolDetector` differs from the table in two places:
  - A signature change pairs only keys missing on the other side (same parent, kind and name, in line order). Read literally, the table would pair `find(int)` → `find(long)` with an untouched `find(String)` overload.
  - With no stored body hash, a moved symbol (same key, other path) is compared on its own lines, i.e. its lines without its members'. Also, the enclosing type of an `ADDED` or `DELETED` member is `MODIFIED` when the type exists on both sides. This is the table's "field added → ADDED field + MODIFIED type", applied to deletions too.
- Imports and the package line belong to no symbol, so a change there yields no changed symbol.
- Unknowns: files excluded at ingestion, from both revisions' stats (`EXCLUDED_FILES`).

## Step 6 — Impact traversal + test recommendation (2–3 h)

1. **Seeds:** `MODIFIED`, `SIGNATURE_CHANGED` and `DELETED` symbols.
   - Traverse **head** for modified and signature-changed seeds, and **base** for deleted ones: who used them before deletion.
   - Use reverse direction with the step 3 defaults.
2. **`impacted_symbol` rows:** `symbol_id, depth, via_path (array of symbol ids + relations), is_test`.
3. **Test recommendation (`TestRecommender`):**
   - **Reachability:** impacted symbols with `is_test = true` (a test method that transitively calls a changed symbol). Reason: `"calls <changed symbol> via <path>"`, with confidence by depth: 1 → HIGH, 2 → MEDIUM, 3 → LOW.
   - **Naming convention:** for each changed type `Foo`, test classes named `FooTest`, `FooTests`, `FooIT`, `FooIntegrationTest` in the revision. Reason: `"naming convention"`, confidence MEDIUM, at class level (all its test methods).
   - **Merge** by test method, keeping the strongest reason, and listing others as secondary.
   - **Output:** `RecommendedTest(testSymbolKey, path, startLine, endLine, granularity METHOD|CLASS, confidence, reasons[])`.
   - **Unknowns:** changed symbols with **no** reachable test are listed. They feed the VERIFIED finding "no test reaches this change".
4. **Tests:** a test reaching a change at depth 2 → MEDIUM with the correct path; naming-only match; merge of both; untested change reported.

**Done when:** for a hand-made change in the fixture project, the recommended tests and reasons are exactly as expected.

**As built (2026-12-20):**
- **One walk per changed symbol**, through `SymbolGraphApi` (IN, the configured relations `CALLS`/`REFERENCES`/`OVERRIDES`, depth `devmind.impact.traversal-depth` 3). A shared walk lists each symbol once, from the nearest seed, so a test reaching two changes would count for only one of them, and the other would get a false "no test reaches it". The walks are capped by `devmind.impact.max-seeds` (200); seeds over the cap make the impact truncated, with an unknown. Merged, the impact keeps each symbol once by its shortest path, up to `max-impacted` (500).
- **Seeds:** the plan's `MODIFIED`, `SIGNATURE_CHANGED` and `DELETED`, **plus added methods and constructors**. Without them, an added method's own new test would never be found, and every added method would be a test gap.
- **Recommendations:**
  - A test method is recommended as itself. Any other test symbol reached (a field, a class) is recommended as its nearest type (`CLASS`).
  - A test reached in base, from a deleted symbol, is recommended at its head location if it still exists there.
  - A changed test is recommended itself (`CHANGED_TEST`, HIGH). This rule isn't in the plan, but it would be odd to leave out.
  - Naming covers every type around the changed symbol (`Owner.Inner` → `OwnerTest` too).
  - A class-level naming reason also joins the reasons of each recommended method of that class.
- **Untested:** changed methods and constructors of main code (not deleted) that no reachability reason and no naming reason for an enclosing type covers.
- Reasons read from the test to the change. An edge walked against its direction is shown reversed: `ApiTest#t() -CALLS-> Api#f() <-OVERRIDES- Impl#f()`.
- `ChangeAnalyzerTest` holds the done-when fixture:
  - Change: an interface implementation edited, a static method deleted while a caller still calls it, a method added, a file moved unchanged, and a `.env` that ingestion excludes.
  - Result: exactly three recommendations and one untested change.

## Step 7 — Deterministic (VERIFIED) findings (1–2 h)

`VerifiedFindingRules`, each a small class implementing `FindingRule`, unit-tested on its own:

| Rule | Condition | Category · Severity |
|---|---|---|
| Public signature change | `SIGNATURE_CHANGED` or `DELETED` on a `public` or `protected` member with ≥ 1 in-repo caller | `API_COMPATIBILITY` · HIGH if callers ≥ 5, else MEDIUM |
| Dangling reference | `DELETED` symbol still referenced by head symbols (edges in head with `target_ref` matching, or name-match candidates) | `BROKEN_REFERENCE` · HIGH |
| No reachable test | a changed method with no recommended test | `TEST_GAP` · MEDIUM |
| Security-sensitive change | changed member, or its type, carries `@PreAuthorize`, `@Secured`, `@RolesAllowed`, or lives in a class annotated `@Configuration` that defines a `SecurityFilterChain` bean | `SECURITY` · HIGH |
| Transaction boundary change | changed member annotated `@Transactional`, or annotation added or removed | `DATA_INTEGRITY` · MEDIUM |
| HTTP contract change | changed member annotated with `@RequestMapping`/`@GetMapping`/… or a request/response DTO type used by one | `API_CONTRACT` · MEDIUM. **Never fires on PetClinic's controllers:** their mappings live in the generated `*Api` interfaces, which aren't indexed (devlog, M2 step 10). Report that as an unknown; don't add a PetClinic special case. |
| Wide blast radius | impacted symbol count ≥ 50, or traversal truncated | `BLAST_RADIUS` · MEDIUM |

Each finding has `basis = VERIFIED`, `confidence = HIGH`, evidence = the relevant symbols (path + lines), and a `rationale` generated **from a template** with the facts filled in. No LLM is involved.

**Done when:** each rule has positive and negative tests.

**As built (2026-12-20):** one class per rule (`PublicSignatureChangeRule`, `DanglingReferenceRule`, `SecuritySensitiveRule`, `TransactionBoundaryRule`, `HttpContractRule`, `NoReachableTestRule`, `BlastRadiusRule`). `VerifiedFindings` runs them in that order. A rule returns findings plus unknowns. Rationales come from short templates in each rule.
- **Thresholds** in `devmind.impact` (GEN-6): `api-callers-high: 5`, `blast-radius: 50`.
- **Callers** for the signature rule are base `CALLS` at depth 1 of the old symbol. That excludes dispatch, because callers of an interface method still compile when an implementation changes. An interface member without modifiers counts as public.
- **Dangling references** match head edges left without a target (`name/argc`, `Type.name/argc`, a type name) against deleted types and methods. An edge counts only when **no head symbol could be what it means**: no type of that name, or no method of that name and arity (in that type when the call names one). A member of a deleted type is reported with its type.
- **Test code** is left out of every rule except dangling references.
- **Annotations** match by simple name (`@a.b.Secured(..)` → `Secured`) on both sides, so removing `@PreAuthorize` or `@Transactional` counts. Type-level `@Transactional` isn't a member annotation, so it doesn't fire.
- **HTTP mappings hidden in unindexed types:** a changed `@Override` method of a `@RestController`/`@Controller` whose class has an `IMPLEMENTS` edge without a target gives an unknown, `HTTP_MAPPING_NOT_INDEXED`. This is PetClinic's generated `*Api` case, with no PetClinic-specific code.
- `BLAST_RADIUS` evidence is the changed symbols that the impact was walked from.

## Step 8 — LLM (INFERRED) findings (2–3 h)

1. **Prompt `impact-risk.v1`** (system + user templates):
   - **system:** the same untrusted-evidence rules as QA; "Identify plausible risks of this change that are NOT already listed as verified findings. Each finding must cite evidence ids. Do not claim certainty. Do not repeat verified findings.";
   - **user:**
     - the diff hunks, with limited context lines, as evidence blocks `D1..Dn`;
     - changed symbols with their change types;
     - impacted symbols as evidence `E1..En` (the member chunk, including the via path), budget-packed with the top-ranked by depth and caller count;
     - the verified findings, as a summary list, so the model avoids duplicates.
2. **Output records:**
   ```java
   record RiskModelOutput(@NotNull @Size(max = 10) List<@Valid RiskItem> findings) {}
   record RiskItem(@NotNull Category category, @NotNull Severity severity, @NotNull Confidence confidence,
                   @NotBlank @Size(max = 200) String title, @NotBlank @Size(max = 2000) String rationale,
                   @NotEmpty @Size(max = 8) List<@Pattern(regexp = "[DE]\\d{1,3}") String> evidenceIds,
                   @NotNull @Size(max = 6) List<@NotBlank String> recommendedChecks) {}
   ```
3. **Validation:** the same citation rules as QA. Findings that lose all evidence are **dropped**, not converted (counted). Severity is capped at `MEDIUM` for INFERRED findings, so an inferred finding can't outrank a verified HIGH. `basis = INFERRED` always (AI-12).
4. **Dedup:** drop an INFERRED finding if a VERIFIED finding has the same category and an overlapping evidence symbol. Merge INFERRED duplicates with the same category and the same primary symbol.
5. **Degradation:** model invalid or unavailable → the report still completes with VERIFIED findings plus a warning "AI risk analysis unavailable".
6. **Tests (FakeChatModel):** valid findings stored as INFERRED; an invalid evidence ID is dropped; severity cap; dedup against verified; model failure → report with a warning.

**Done when:** all paths are tested, and the prompt snapshot is committed.

**As built (2026-12-20):** `RiskAnalyst` (application) runs after the VERIFIED rules, inside `ChangeAnalyzer.analyze`. It makes one call through `ChatModelPort` (purpose and prompt `impact-risk`, v1), which includes the port's single repair (AI-4). Budget, temperature and timeout are in `devmind.impact.risk` (AI-8).
- **Evidence (`RiskEvidencePacker`, pure):**
  - Edits `D1..` come first, in file order: each hunk of a modified file with 3 context lines, and each added or deleted file whole. Renamed files show nothing.
  - Then impacted main-code symbols `E1..`: nearest first and, at the same depth, those that more of the impact's paths go through. Tests are left out, since the test plan covers them.
  - Each block is at most 80 lines, and all blocks share an estimated 4500-token budget. A block that doesn't fit, or whose path, symbol or path text can't be quoted in the tag, is left out and counted. Smaller blocks after it still go in.
  - An edit stands for its changed lines and the innermost symbol it overlaps (BASE side for a deletion). A whole file stands for its top-level type. An import edit has no symbol, so `EvidenceRef.symbolKey` is now nullable.
  - An `E` block's `via` gives its path to the change in words read from the block's code, e.g. `CALLS a.Api#f() OVERRIDDEN_BY a.Impl#f()`. Angle brackets would be unsafe in a tag attribute. `ImpactPaths` holds both renderings, and the arrow one is moved out of `TestReason`.
- **Prompt lists:** changed symbols (at most 40, then a count) and the VERIFIED findings as `category: title` (at most 20, then a count, or `- none`).
- **Output:** the plan's records, except that `category`, `severity` and `confidence` are strings whose `@Pattern` lists the enum names. The structured-output schema generator has no enums. `RiskModelOutputTest` keeps the patterns equal to the enums, and also snapshots the schema. `recommendedChecks` items are capped at 300 characters.
- **Validation (`InferredFindings`, pure):**
  - Unknown IDs are dropped and counted, and repeated IDs are kept once. An item left without evidence is dropped and counted.
  - Severity is capped at `MEDIUM`. Confidence is the model's own.
  - An item is a repeat of a VERIFIED finding when the category is the same and they share an evidence symbol key. Repeats are dropped and counted.
  - Items with the same category and primary symbol (the first evidence) merge into the first: strongest severity and confidence, first title and rationale, every evidence and check once.
  - INFERRED findings follow the VERIFIED ones in `ChangeReport.findings`, ordered by severity.
- **`Finding.recommendedChecks`** carries the model's checks; VERIFIED findings have none. It maps to `risk_finding.recommended_tests` in step 9.
- **`ChangeReport.risk` (`RiskAnalysis`):**
  - Status: `COMPLETED`, `SKIPPED` (no changed symbol, or nothing fit the budget), or `UNAVAILABLE`.
  - Counts: evidence items, blocks left out, dropped findings and citations, repeats, merges.
  - The `llm_call` ID. Step 9 stores all of this in `analysis_run.summary`.
- **Degradation:** on a timeout, a model-server error or output that never validates, the report keeps its VERIFIED findings. It gets the warning `AI risk analysis unavailable: <reason>. Only VERIFIED findings are listed.` in `ChangeReport.warnings`.
- Tests:
  - `InferredFindingsTest`: kept as INFERRED, unknown IDs, findings without evidence, the cap, repeats of VERIFIED findings (same category only), an import edit repeats nothing, merging, order.
  - `RiskEvidencePackerTest`: context, deletions, added and deleted files, cuts, budget and unquotable paths, ranking, inverse labels.
  - `RiskModelOutputTest`: schema snapshot, patterns, constraints.
  - `RiskPromptTest`: prompt snapshot `impact-risk.v1.expected.txt`, no repository content in the system message, counts, no forged blocks.
  - `ChangeAnalyzerTest` with `FakeChatModel`: the exact evidence the model sees; one answer that exercises every validation rule, with the audit row; a timeout; invalid output after the repair.

## Step 9 — Analysis schema, job, endpoints (2 h)

**`V11__analysis.sql`:**
```sql
CREATE TABLE analysis_run (
  id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  public_id         uuid   NOT NULL UNIQUE,
  project_id        bigint NOT NULL REFERENCES project(id) ON DELETE CASCADE,
  base_revision_id  bigint NOT NULL REFERENCES repository_revision(id) ON DELETE CASCADE,  -- READY at submit (decision 2)
  head_revision_id  bigint NOT NULL REFERENCES repository_revision(id) ON DELETE CASCADE,
  base_ref          text   NOT NULL,
  head_ref          text   NOT NULL,
  status            text   NOT NULL CHECK (status IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
  job_id            bigint REFERENCES job(id) ON DELETE SET NULL,
  config            jsonb  NOT NULL,
  summary           jsonb  NOT NULL DEFAULT '{}'::jsonb,   -- counts, unknowns, warnings, timings
  created_at        timestamptz NOT NULL,
  finished_at       timestamptz
);
CREATE INDEX analysis_run_project_idx ON analysis_run (project_id);
CREATE INDEX analysis_run_base_idx    ON analysis_run (base_revision_id);
CREATE INDEX analysis_run_head_idx    ON analysis_run (head_revision_id);
CREATE INDEX analysis_run_job_idx     ON analysis_run (job_id);

CREATE TABLE changed_symbol (
  analysis_run_id bigint NOT NULL REFERENCES analysis_run(id) ON DELETE CASCADE,
  symbol_key      text   NOT NULL,
  base_symbol_id  bigint REFERENCES code_symbol(id) ON DELETE CASCADE,
  head_symbol_id  bigint REFERENCES code_symbol(id) ON DELETE CASCADE,
  change_type     text   NOT NULL CHECK (change_type IN ('ADDED','MODIFIED','DELETED','SIGNATURE_CHANGED')),
  PRIMARY KEY (analysis_run_id, symbol_key)
);
CREATE INDEX changed_symbol_base_idx ON changed_symbol (base_symbol_id);
CREATE INDEX changed_symbol_head_idx ON changed_symbol (head_symbol_id);

CREATE TABLE impacted_symbol (
  analysis_run_id bigint NOT NULL REFERENCES analysis_run(id) ON DELETE CASCADE,
  symbol_id       bigint NOT NULL REFERENCES code_symbol(id) ON DELETE CASCADE,
  depth           int    NOT NULL,
  via_path        jsonb  NOT NULL,
  is_test         boolean NOT NULL,
  PRIMARY KEY (analysis_run_id, symbol_id)
);
CREATE INDEX impacted_symbol_symbol_idx ON impacted_symbol (symbol_id);

CREATE TABLE risk_finding (
  id                bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
  analysis_run_id   bigint NOT NULL REFERENCES analysis_run(id) ON DELETE CASCADE,
  category          text   NOT NULL,
  severity          text   NOT NULL CHECK (severity IN ('LOW','MEDIUM','HIGH')),
  confidence        text   NOT NULL CHECK (confidence IN ('LOW','MEDIUM','HIGH')),
  basis             text   NOT NULL CHECK (basis IN ('VERIFIED','INFERRED')),
  title             text   NOT NULL,
  rationale         text   NOT NULL,
  evidence          jsonb  NOT NULL,
  recommended_tests jsonb  NOT NULL DEFAULT '[]'::jsonb,
  validation        jsonb  NOT NULL DEFAULT '{}'::jsonb
);
CREATE INDEX risk_finding_run_idx ON risk_finding (analysis_run_id);
```
(Recommended tests at report level go in `summary.recommendedTests`. The per-finding `recommended_tests` holds checks tied to that finding.)

**`AnalysisJobHandler`** (job type `ANALYSIS`). Each phase is recorded in progress and heartbeated:
1. diff;
2. changed symbols;
3. traversal;
4. tests;
5. verified findings;
6. inferred findings;
7. persist and finish.

The revisions were checked READY at submit. If one is deleted before the job runs, the job fails with a clear reason.

Idempotency key = `baseRevisionId + headRevisionId + configHash`. Revision IDs already include the index config.

**Endpoints** (owner-scoped, added to the authz matrix):
- `POST /api/projects/{projectId}/analyses {baseRef, headRef}` → 202 `{analysisId, jobId}`, or 409 `revision-not-ready` (problem detail, API-4) when either revision isn't READY;
- `GET /api/analyses/{analysisId}` → status, summary, changed symbols, recommended tests, unknowns;
- `GET /api/analyses/{analysisId}/findings?basis=&severity=` → findings;
- `GET /api/analyses/{analysisId}/graph` → nodes and edges for the UI (capped at 150 nodes, with a `truncated` flag).

**Integration test:** the fixture project with a two-commit change → the full report, asserted end to end with FakeChatModel.

**Done when:** an analysis of two PetClinic commits (e.g. pinned SHA vs. a local commit you make) completes through the API.

**As built (2026-12-22):** owner decisions of 2026-12-22 are in the devlog.
- **Schema:** the plan's tables, plus the following.
  - `analysis_run`:
    - `job_id` is UNIQUE (`analysis_run_job_uk`, replacing the plain index), so a repeated POST finds the same run;
    - `base_ref` and `head_ref` are 1–200 characters.
  - `changed_symbol` and `impacted_symbol` keep a **snapshot** of each symbol: key, kind, path, lines and `is_test`. A report then reads without joining the index. `changed_symbol` also has:
    - `base_symbol_key` (the old key of a SIGNATURE_CHANGED symbol) and `ordinal`;
    - CHECKs that only ADDED has no base symbol and only DELETED has no head symbol.
  - `impacted_symbol` has `side` in its primary key. Symbols belong to blobs, which both revisions share, so the same symbol can be impacted on both sides. `via_path` is `{"seed": key, "hops": [{relation, provenance, from, to}]}`.
  - `risk_finding` has a CHECK on `category` and an `ordinal` that keeps the report's order. `validation` is `{"prompt": "impact-risk.v1"}` for INFERRED findings.
  - Everything else of the report (commits, files, recommended tests, untested, unknowns, warnings, risk counts, duration) goes in `analysis_run.summary`. That includes the `llm_call` ID, which no API exposes.
- **Job link:** `JobRef` and `JobContext` expose the internal job ID (`internalId()`, `internalJobId()`), for server-side joins only (API-5). The handler finds its run by `job_id`.
- **Public `ImpactApi`:**
  - `startAnalysis(projectId, baseRef, headRef)` returns `AnalysisRef(id, jobId, status)`;
  - `status(projectId, analysisId)`;
  - report reads for other modules wait for step 12.
- **Submit (`AnalysisService`):**
  - Both refs resolve to READY revisions through `IndexingApi.readyRevision`, which raises 404 or 409 (`revision-not-ready`, `-ambiguous`, `-outdated`).
  - Then one transaction submits the job, with key `baseRevisionId:headRevisionId:configHash`, and inserts the run (`ON CONFLICT (job_id) DO NOTHING`). A worker can't claim a job whose run isn't there yet.
  - `configHash` is SHA-256 of the analysis settings, including the prompt version. The graph's node cap isn't part of it.
- **`AnalysisJobHandler`:**
  - Reports the seven phases as `diff`, `changed-symbols`, `traversal`, `tests`, `verified-findings`, `inferred-findings`, `persist`, 0–7 of 7, with a heartbeat before each.
  - A lost lease is retryable (`lease-lost`). The next attempt replaces the run's rows in one transaction.
  - Everything else is permanent, because the analysis is deterministic:
    - `analysis-not-found`: the run went with a deleted revision, through the cascade;
    - the indexing code, such as `revision-not-found`: a revision can't be resolved any more;
    - `analysis-revision-changed`: a commit was re-indexed under a new revision since submit;
    - `analysis-failed`: anything unexpected, logged without content (OBS-3).
  - The run's status follows: RUNNING, then SUCCEEDED or FAILED.
- **Endpoints:**
  - The POST answers 202 with `Location: /api/jobs/{jobId}`, and the same body for a repeated pair.
  - GET returns full SHAs, files with a hunk count, changed symbols, recommended tests with reasons, untested methods, the impacted count, finding counts, unknowns, warnings and the AI status. Until SUCCEEDED, its lists are empty.
  - Findings come VERIFIED first, then INFERRED, unpaged.
  - The graph has changed nodes (depth 0), then impacted ones nearest first, up to `devmind.impact.graph-max-nodes` (150). Node IDs are `SIDE:symbolKey`. Edges come from the via paths and are kept when both ends are in the graph. `truncated` is set when nodes are cut or the traversal was.
  - A non-owner gets 404 `analysis-not-found` (API-8). Requests by analysis ID check ownership through the run's project.
- **Tests:**
  - `AnalysisApiTest`: the fixture end to end through HTTP with the handler run directly; a repeated POST; 409; a revision deleted before the job; a lost lease, then a retry without duplicate rows; the graph cap.
  - `AuthorizationMatrixTest`: the four endpoints.
  - `ChangeAnalyzerTest` now shares `ImpactFixture`.
  - `JobRunnerTest`'s "no handler" case builds a runner with only its EVAL handler, since ANALYSIS now has one.

## Step 10 — Mutation ground truth (2–3 h) · `evaluation/impact/petclinic-rest/`

1. **Write 10–15 mutation patches** against the pinned SHA, on a scratch branch of the target clone. Mix:
   - condition flips in a service method;
   - a changed validation rule;
   - a changed repository query method;
   - a changed DTO field mapping;
   - a changed controller status code;
   - a signature change (with the callers updated, so it still compiles);
   - a deleted unused method (expected: no failing tests, which checks precision);
   - a change in a class with no tests (expected: TEST_GAP).

   Each patch: `git diff > NN-<slug>.patch`, then `git checkout -- .`
2. **Recorder script** `evaluation/impact/record.ps1` (ADR-0011 calls it `record.sh`; the PowerShell version is the Windows equivalent):
   ```powershell
   param([Parameter(Mandatory)][string]$TargetPath, [Parameter(Mandatory)][string]$Sha, [string]$PatchDir = $PSScriptRoot + '\petclinic-rest')
   $ErrorActionPreference = 'Stop'
   Push-Location $TargetPath
   try {
     git checkout --quiet $Sha
     foreach ($p in Get-ChildItem $PatchDir -Filter *.patch | Sort-Object Name) {
       git checkout --quiet -- . ; git clean -fdq
       git apply --whitespace=nowarn $p.FullName
       & .\mvnw.cmd -q test 2>&1 | Out-Null            # failures expected; don't stop
       $failed = Select-Xml -Path target\surefire-reports\TEST-*.xml -XPath '//testcase[failure or error]' |
                 ForEach-Object { "$($_.Node.classname)#$($_.Node.name)" } | Sort-Object -Unique
       $out = [IO.Path]::ChangeExtension($p.FullName, '.failing.txt')
       Set-Content -Encoding UTF8 -Path $out -Value $failed
       Write-Host ("{0}: {1} failing" -f $p.Name, @($failed).Count)
     }
   } finally { git checkout --quiet -- . ; git clean -fdq; Pop-Location }
   ```
   If the target needs JDK 21 (M0 step 3.3), set `JAVA_HOME` before running.
3. **Dataset** `evaluation/datasets/impact-petclinic-rest.yaml`:
   ```yaml
   datasetVersion: 1
   target: petclinic-rest
   baseRevision: <PINNED_SHA>
   cases:
     - id: i01
       patch: evaluation/impact/petclinic-rest/01-owner-lastname-validation.patch
       expectedChangedSymbols: ["<qualified#method(params)>"]
       failingTests: evaluation/impact/petclinic-rest/01-owner-lastname-validation.failing.txt
       notes: "Flip of the lastName length check"
   ```
   To analyze a patch, the evaluation runner needs a **head revision**:
   - on a scratch clone of the target, apply the patch and commit it to a throwaway local branch;
   - index that commit, and use it as head.

   Do this automatically in `--devmind.evaluation.mode=impact`, using a per-case temp clone of the local target. Index the head commit and wait for READY in the runner, as the QA mode already does, before starting the analysis (decision 2).
4. **Sanity checks:** every patch applies cleanly; every behaviour-changing patch has ≥ 1 failing test unless intended otherwise; record those exceptions in `notes`.

**Done when:** patches, `.failing.txt` files and the dataset are committed.

**As built (2026-12-23):**
- **14 patches** in `evaluation/impact/petclinic-rest/`, each one edit to main code at the pinned SHA, by kind:
  - condition flips: i01 `ClinicServiceImpl#findOwners`, i12 `EntityUtils#getById` (wide blast radius, 28 failing);
  - a removed condition: i11 `UserServiceImpl#saveUser`;
  - validation rules: i02 `PetAgeValidator#isValid`, i13 `@NotEmpty` off the `Person#firstName` field;
  - repository queries: i03 JDBC paged order, i04 Spring Data `countQuery`, i14 Spring Data pet delete;
  - a MapStruct mapping: i05 `VisitMapper#toVisitDto`;
  - status codes: i06 `addOwner`, i07 `deletePet`;
  - a signature change with callers that still compile: i08 `findVisitsByPetId(int -> Integer)` on the interface and the implementation;
  - an unused method deleted: i09 `BindingErrorsResponse#toJSON()`;
  - untested code: i10 `RootRestControllerV1#redirectToSwagger`, marked `expectTestGap: true`.
- **`record.ps1`**, changed from the plan's sketch so it can't corrupt the ground truth or the clone:
  - it refuses a clone with uncommitted changes or untracked files, and returns the clone to its branch or commit at the end;
  - it deletes `target/surefire-reports` before each run, and stops when a run leaves no reports (e.g. a compile error) instead of writing stale results;
  - it writes UTF-8 without BOM, with LF line endings;
  - it adds `-Offline` (Maven `-o`) and `-Only <prefix>` to re-record single patches;
  - Maven runs under `ErrorActionPreference = 'Continue'`, because Windows PowerShell 5.1 turns redirected stderr into a terminating error.

  It was run on a scratch clone of the target: 14 patches, about 48 s each, 11 min in all.
- **Sanity checks:**
  - every patch applied cleanly;
  - every behaviour change fails ≥ 1 test, except i14. That is a real blind spot of the suite: `shouldDeletePet` deletes a pet that has no visits. It is kept and explained in its notes.
  - i08, i09 and i10 fail no test, by intent.
- **Dataset `evaluation/datasets/impact-petclinic-rest.yaml`:** the plan's fields plus `kind` and `expectTestGap`.
  - `expectedChangedSymbols` use the index's key format (`fully.qualified.Type#member(ErasedParamTypes)`, innermost symbol). They were read from the patches.
  - Inherited tests appear under their concrete classes. Five cases (i01, i03, i04, i11, i12) need the step 12 matcher's abstract-to-subclass rule.
- **Not in this step:** creating head revisions automatically (`--devmind.evaluation.mode=impact`, item 3). It belongs to the step 12 runner.
- `.editorconfig` keeps trailing whitespace in `*.patch`: a blank context line is a single space.

## Step 11 — UI: impact (3–4 h) · `features/impact`

1. **Analysis form** (`/projects/:projectId/analyses/new`): pick base and head from the indexed revisions (or type refs), then submit → poll the job (reuse the M2 polling).
2. **Report page** (`/analyses/:analysisId`), with sections:
   1. **Summary:** counts and unknowns. Unknowns are prominent: truncation, unresolved calls, excluded paths, "frontend not analyzed".
   2. **Changed symbols:** a table with change type → deep link to code (head or base revision).
   3. **Findings:** grouped by severity, each with a **text badge** `VERIFIED` or `INFERRED` (FE-11: never colour alone). Expand to see the rationale and evidence links.
   4. **Recommended tests:** confidence, reason and an expandable "why" path (`Test#method → … → Changed#method`).
   5. **Impact graph:** Cytoscape, ≤ 150 nodes, with the dagre (or elk) layout.
      - node shape by kind; test nodes distinct; changed nodes outlined;
      - edge style by provenance: solid = STATIC_RESOLVED, dashed = STATIC_NAME_MATCH, dotted = HEURISTIC;
      - a legend;
      - clicking a node opens its code.
3. **Cut line:** if behind schedule, replace the graph with an indented path list. The report is complete without it.
4. **Tests:** badge rendering; grouping; graph data mapping (pure function, from the API to Cytoscape elements); the truncation notice.

**Done when:** an analysis in the browser shows all sections, and every link opens the right lines.

**As built (2026-12-26):** `frontend/src/app/features/impact/`, lazy-loaded, with no backend change.
- **Routes:** `/projects/:projectId/analyses/new` and `/projects/:projectId/analyses/:analysisId`. The plan had `/analyses/:analysisId`, but `AnalysisResponse` has no project ID, and the explorer links need it. Nesting under the project follows the chat route and needs no API change.
- **Entry point:** the project page shows "Analyze a change" once a revision is READY.
- **Form:**
  - Two text fields with a `<datalist>` of the READY revisions, so a revision can be picked or any ref typed. The newest pair is the default (second-newest as base).
  - Checks: required, at most 200 characters, and head different from base.
  - A refused submit (409 `revision-not-ready`, 404) is toasted with the server's reason.
  - It then polls the job and shows the phase and `done / total`. On SUCCEEDED it opens the report. On FAILED it explains the error code and links to the report.
- **Report:**
  - While the analysis is QUEUED or RUNNING, the report polls `GET /api/analyses/{id}`. Once it has SUCCEEDED, it loads the findings and the graph. Each of those sections fails and retries on its own.
  - It has states for 404 (not found or not yours), FAILED and any other error (FE-10).
  - **Summary:**
    - commits, counts, the model's status and duration;
    - a boxed "What this analysis could not see" with the API's unknowns, plus a fixed "Frontend not analyzed" item;
    - warnings, the changed symbols no test reaches, and the changed files.
  - **Changed symbols:** a table that links each symbol to its side's revision. A deleted symbol's side is BASE.
  - **Findings:** grouped HIGH → LOW, each with a VERIFIED or INFERRED text badge (FE-11) and its category and confidence. Each expands to its rationale (as text), its checks and its evidence links.
  - **Tests to run:** each test links to its head lines and expands to every reason. A REACHES reason shows the server's path (`Test#t() -CALLS-> …`).
  - **Graph:**
    - Cytoscape with dagre, changed symbols on the left. Node shape follows kind; changed nodes have a thick outline and tests a double one. Edge line style follows provenance. There's a text legend.
    - Clicking a node opens its code. The same nodes are also listed as text with buttons, because a canvas isn't accessible.
    - A notice appears when `truncated` is set.
    - Cytoscape and dagre load on first draw, through the `GRAPH_RENDERER` token, so they stay out of every other bundle: lazy chunks of 121 kB and 15 kB transfer. The initial bundle is unchanged at 663.56 kB.
- **Tests (31 new):** `toElements` (shapes, line styles, classes, dropped stray and repeated edges); severity grouping, `codeLink` and `shortKey`; `FindingList` (badges in words, group order, rationale as text, evidence `href`); `ImpactGraph` with a stub renderer (draw, click, truncation notice, text list, legend, empty state, draw failure, destroy); `ReportStore` (poll to SUCCEEDED, then findings and graph, FAILED, 404, 500, graph retry); `AnalysisFormStore` (READY filter, POST and job polling, 409, lost job).
- **Not checked here:** the browser "Done when" needs the stack with two indexed PetClinic revisions, and is left to the owner. A headless Cytoscape run checked the stylesheet and the dagre direction.

## Step 12 — Impact evaluation + close out (1–2 h)

1. **`--devmind.evaluation.mode=impact`**, per case:
   - create the head revision;
   - run the analysis;
   - compare with the ground truth.
2. **Metrics:**
   - **Changed-symbol precision/recall** vs `expectedChangedSymbols`.
   - **Test recall** = |recommended ∩ failing| ÷ |failing|, primary, at **method** level. Class-level recommendations count as covering every method of that class. Report class-level recall separately too.
   - **Matching inherited tests:** Surefire names a failing test by its **concrete** class (`ClinicServiceJpaTests#shouldFindOwnersByLastName`), but the method is declared in the abstract base (`AbstractClinicServiceTests`). A recommendation of `Abstract…#m` covers `Sub#m` for every in-repo subclass, found through `EXTENDS` edges. Define this in the matcher before the first run, and unit-test it.
   - **Test precision** = |recommended ∩ failing| ÷ |recommended|. Report it with the **lower-bound caveat** ([ADR-0011](../adr/0011-evaluation-as-code.md)).
   - **Recall by confidence bucket:** HIGH, MEDIUM, LOW.
   - **TEST_GAP correctness** on the "no tests" cases.
   - **Risk-finding precision** (manual): review INFERRED findings in `impact-petclinic-rest.review.yaml` (actionable and relevant: yes/no), and report VERIFIED and INFERRED separately.
   - **Latency** per analysis, and LLM tokens and cost.
3. Commit the report and the review summary.

**As built (2026-12-26), run still to do.** Owner decisions of 2026-12-26: plumbing script, the owner's clone, a public read model.
- **Head commits:** `evaluation/impact/prepare-heads.ps1`.
  - It builds each patch's commit with a temporary index: `read-tree`, `apply --cached`, `write-tree`, `commit-tree` with a fixed author, committer, date and message, and no signature. It then sets `refs/devmind-impact/iNN`.
  - It never touches the working tree, the real index, HEAD or the branches. The Java app writes to no repository.
  - SHAs are deterministic: two clones gave the same 14. The dataset (now v2) records them as `headCommit`, and `-Check` compares against it.
- **Impact module:**
  - `ImpactApi.report(projectId, AnalysisId)` returns a public `AnalysisReportView`: status, SHAs, changed symbols, recommended tests with reason kinds, untested, findings with evidence ranges, unknowns, warnings and the model run. Enumerated values are names as text, so internal types stay internal.
  - `RiskAnalysis` (in `analysis_run.summary`) also keeps the model, tokens, latency and cache flag. It's JSON, so there's no migration.
- **Runner:** `--devmind.evaluation.mode=impact`, with new setting `analysis-timeout` (30m).
  - It indexes the base and each head through the existing `RevisionPreparation`, then starts each analysis and polls its status.
  - A case that can't be indexed or analyzed is reported as ERROR, and the run goes on.
  - `V12` widens `evaluation_run.mode` to IMPACT. Impact datasets have no split, so runs record ALL.
- **Matcher (`TestMatcher`, defined before any run):**
  - A recommendation covers a failing `Class#method` when the recommendation's class is that class or one it extends in the head revision (`EXTENDS` edges, up to 5 hops, followed from the failing test's concrete class), and either it is class-level or the method names match (parameters ignored).
  - Nested classes are compared with `.`.
- **Metrics (`ImpactScorer`):** micro-averaged over the cases that SUCCEEDED.
  - Method-level test recall; class-level recall; precision as a lower bound.
  - Recall by confidence, cumulative (≥ HIGH, ≥ MEDIUM, all).
  - Recall per case kind.
  - Changed-symbol precision and recall.
  - TEST_GAP: flagged when a changed method is untested or there's a TEST_GAP finding, reported on the expected-gap cases and as false alarms on the others.
  - Findings by basis, latency, tokens and estimated cost.
- **Review:** the run writes `<report>.review.yaml` with every finding (VERIFIED and INFERRED), to mark `actionable` and `relevant`. `--devmind.evaluation.mode=impact-review-summary` writes `<report>.review.md` with precision per basis.
- **Tests:** `TestMatcherTest`, `ImpactScorerTest`, `ImpactDatasetValidatorTest` (which also parses and validates the committed dataset and checks its files), `ImpactReviewSummaryTest`, `ImpactEvaluationTest` (indexed fixture revisions, scripted `ImpactApi`, reports, review round trip, V12 row) and two `AnalysisApiTest` cases for `ImpactApi.report`.
- **Not done here:** the run itself and the review. They need the dev database, the local model and the refs in the owner's clone; the commands are in CLAUDE.md.

### Exit checklist (from PLAN.md M5)
- [ ] Edges with provenance; resolution rate recorded
- [ ] Bounded traversal with cycle, fan-out and node limits; truncation surfaces as unknowns
- [ ] A real diff produces a report in which every finding is labelled VERIFIED or INFERRED, with evidence
- [ ] Recommended tests have reasons and paths
- [ ] Mutation ground truth committed; impact eval report committed (test recall and precision with caveat)
- [ ] Experiment B committed, and the graph-expansion default justified
- [ ] Authz matrix covers all analysis endpoints

### Wrap-up
Devlog entry (resolution rate, test recall, surprises), "Current milestone" → M6, tag `m5`.

## Pitfalls
- **SymbolSolver memory and time:** reuse one `CombinedTypeSolver` per revision (it caches), and clear it after the job. Don't build one per file.
- **Generated sources:** if PetClinic's controllers implement OpenAPI-generated interfaces (excluded from indexing), `IMPLEMENTS` edges to them stay unresolved. The UI should show these as unknowns, not as a clean graph.
- **Lombok-free but MapStruct:** generated mapper implementations are absent. Calls into mapper interfaces stop at the interface. Say so in the limitations.
- **Overfitting test recommendation to the patches:** design the rules first, then run the eval. Don't add a special case per failing patch.
- **Severity inflation:** keep the INFERRED severity cap. Reviewers trust a tool that undersells.
- **MockMvc controller tests have no call edges** (checked at `5180cc9`, 2026-12-15). The 8 `*RestControllerV1Tests` and `V2RestControllersTests` reach controllers over HTTP (`mockMvc.perform(...)`), and they mock `ClinicService` with `@MockitoBean`. Reachability can't find them, and only the naming convention (`OwnerRestControllerV1` → `OwnerRestControllerV1Tests`) recommends them. A mutation in a service doesn't fail them, because the service is mocked. Expect controller-patch recall to come from naming alone, and report it per patch type. Linking tests to endpoints is M8's `HTTP_CALLS`, not M5.
- **Abstract test bases:** `AbstractClinicServiceTests` and `AbstractUserServiceTests` hold the test methods, and four profile subclasses each run them. Reachability finds the abstract methods; the eval matcher must expand them to the subclasses (step 12).
- **Service tests call the interface:** `clinicService.findOwnerById(...)` targets `ClinicService`, so reaching `ClinicServiceImpl` depends on the step 2 override hop. Each repository interface has two in-repo implementations (`Jdbc…RepositoryImpl`, `Jpa…RepositoryImpl`), so those hops are `HEURISTIC`. The third, `SpringData…Repository`, is an interface that Spring Data implements at runtime, so there's no code behind it to traverse. That's an unknown, not a gap in the graph.
