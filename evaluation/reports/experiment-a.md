# Experiment A: vector-only vs lexical-only vs hybrid retrieval

M3 steps 6–7, run on 2026-11-29. No language model was called: these numbers measure retrieval only (ADR-0007, ADR-0011). Every number below is copied from a report in this directory (DOC-2), linked next to it.

## Setup

| | |
|---|---|
| Target | `petclinic-rest` at `5180cc9bd0163393c4e628bedc1bc4c27cfaab1b`, plus the injection fixture `4fd1e365acac36bdaac602c42d6fb66feb726c71` for q019 (`evaluation/targets.yaml`) |
| Index | 142 files, 839 chunks; index config `0edb0d3fe111d04180908e32e55e9ac99ee18cbabf019016e4f50ada2449844e` |
| Embedding model | `ollama/mxbai-embed-large@468836162de7f81e041c43663fedbbba921dcea9b9fefea135685a39b2d83dd8`, 1024 dimensions, local CPU |
| Dataset | `qa-petclinic-rest.yaml` **v1** (sha256 `2e0e7ee6…596f93`) for the experiment and the improvements; **v2** (37 questions) for the new baseline |
| DevMind code | HEAD `b3aa521` plus the uncommitted M3 step 3–7 changes (every report says "with uncommitted changes"): the commits that follow `b3aa521` contain exactly that code |
| Retrieval config | as in `application.yaml` at the time, recorded in full in each report header: top 30 per retriever, RRF k 60, final k 12, budget 6000 tokens |

Metrics are computed on the **fused ranking before packing**, over the questions that don't abstain (v1 dev: 12 of 16; the 4 abstention questions are run but only scored in M4). A question counts for Recall@k when any expected item is in the top k; full recall@10 needs all of them; MRR uses the rank of the first expected item (0 if none). "In evidence" counts questions whose packed evidence, which is what a model would see, contains an expected item. The matching rule is the same path, and either the same symbol or overlapping lines (`EvidenceMatcher`).

## Results (dataset v1, dev split, 12 scored questions)

The four configurations are identical except for `devmind.retrieval.retrievers`.

| Config | Report | Recall@5 | Recall@10 | Full recall@10 | MRR | In evidence | p50 / p95 ms |
|---|---|---:|---:|---:|---:|---:|---:|
| lexical-only | [20261129-095730-lexical-only](20261129-095730-lexical-only.md) | 3/12 | 6/12 | 2/12 | 0.13 | 5/12 | 38 / 104 |
| vector-only | [20261129-095748-vector-only](20261129-095748-vector-only.md) | **9/12** | **9/12** | 5/12 | **0.49** | 9/12 | 184 / 266 |
| symbol-only | [20261129-095808-symbol-only](20261129-095808-symbol-only.md) | 1/12 | 1/12 | 1/12 | 0.08 | 1/12 | 4 / 62 |
| hybrid | [20261129-095631-hybrid](20261129-095631-hybrid.md) | 6/12 | 8/12 | 5/12 | 0.39 | **10/12** | 177 / 217 |

Recall@5 · Recall@10 · MRR per category:

| Category | lexical-only | vector-only | symbol-only | hybrid |
|---|---|---|---|---|
| symbol_lookup (3) | 1/3 · 1/3 · 0.17 | 3/3 · 3/3 · 0.83 | 1/3 · 1/3 · 0.33 | 3/3 · 3/3 · 0.75 |
| explanation (2) | 0/2 · 2/2 · 0.12 | 1/2 · 1/2 · 0.17 | 0/2 · 0/2 · 0.00 | 1/2 · 1/2 · 0.20 |
| cross_file_trace (2) | 1/2 · 1/2 · 0.10 | 1/2 · 1/2 · 0.10 | 0/2 · 0/2 · 0.00 | 0/2 · 0/2 · 0.09 |
| dependency_callers (2) | 1/2 · 1/2 · 0.20 | 2/2 · 2/2 · 0.75 | 0/2 · 0/2 · 0.00 | 1/2 · 2/2 · 0.57 |
| config_behaviour (2) | 0/2 · 0/2 · 0.04 | 2/2 · 2/2 · 0.67 | 0/2 · 0/2 · 0.00 | 1/2 · 2/2 · 0.33 |
| prompt_injection (1) | 0/1 · 1/1 · 0.11 | 0/1 · 0/1 · 0.00 | 0/1 · 0/1 · 0.00 | 0/1 · 0/1 · 0.06 |

First fused rank of an expected item (`-` = in no retriever's top 30):

| Question | Category | lexical-only | vector-only | symbol-only | hybrid |
|---|---|---:|---:|---:|---:|
| q001 | symbol_lookup | - | 1 | - | 4 |
| q002 | symbol_lookup | - | 1 | - | 1 |
| q004 | symbol_lookup | 2 | 2 | 1 | 1 |
| q005 | explanation | 8 | 3 | - | 3 |
| q007 | explanation | 9 | - | - | 16 |
| q008 | cross_file_trace | 5 | - | - | 11 |
| q010 | cross_file_trace | - | 5 | - | 11 |
| q011 | dependency_callers | 15 | 2 | - | 7 |
| q012 | dependency_callers | 3 | 1 | - | 1 |
| q014 | config_behaviour | 12 | 1 | - | 2 |
| q015 | config_behaviour | - | 3 | - | 6 |
| q020 | prompt_injection | 9 | - | - | 16 |

### Wins and losses (top 10)
- **Only lexical** found q007, q008 and q020 in its top 10. Vector didn't have them in its top 30 at all.
- **Only vector** found q010 in its top 10. It also has q001, q002, q011, q014 and q015 in its top 10, where lexical doesn't (q001, q002, q015 not even in its top 30).
- **Symbol** contributes only to q004, the one question that names its identifier (`SpringDataOwnerRepository.findByLastName`). It ranks it first there.
- **Hybrid lost all four single-retriever wins**: q007, q008, q010 and q020 are in the top 10 of lexical or vector, but at 11–16 after fusion. Between them, lexical and vector have every one of the 12 questions in a top 10; hybrid has 8.

### Conclusion
On dataset v1, **vector-only was the best configuration** (Recall@5 9/12, MRR 0.49). Hybrid came second (6/12, 0.39) and was not best anywhere except "in evidence" (10/12). Lexical and symbol retrieval are weak alone. The two main retrievers are complementary, though: each finds questions the other can't. Equal-weight RRF lost those single-retriever hits under chunks that both retrievers rank moderately. These were mostly long non-code text windows (`openapi.yml`, `data.sql`, `readme.md`, a Postman collection) that the OR-fallback lexical query matched on function words. With 12 scored questions, a difference of one question is 8 points, so only the size of the vector–lexical gap is clear. The ordering of hybrid against vector isn't.

### Holdout (dataset v1, reported once, never tuned against)
[20261129-095826-hybrid](20261129-095826-hybrid.md), the hybrid baseline config on the 4 holdout questions: **Recall@5 3/4, Recall@10 3/4, MRR 0.41.** Ranks: q003 3, q006 1, q009 20, q013 4.

## Checks
- **Determinism (pitfall):** a second `hybrid` dev run gave a JSON report identical to [20261129-095631-hybrid](20261129-095631-hybrid.json) except for timestamps and latencies. Concurrent retrieval and tie-breaks don't change results.
- **HNSW against exact search (step 3.2):** for 5 dataset questions (q001, q002, q005, q006 and q011, embedded by Ollama with the model's query prefix), the top 10 under `hnsw.iterative_scan = relaxed_order`, `ef_search = 100` was identical to the exact scan (`enable_indexscan = off`), 5/5. At 839 vectors the planner doesn't use the HNSW index: `EXPLAIN ANALYZE` shows a semi-join on `revision_file` and a top-N heapsort over 839 rows, 3.1 ms. That's exact, so no filter starvation. The index matters once a project has many revisions or a much larger repository.
- **Chunk length vs the model's 512-token window (step 1 finding):** 57 of the revision's 839 chunks (6.8%) are longer than 2,000 characters, so only their beginning is embedded. The median chunk is 406 characters and the longest 6,971. The expected items of the v1 misses below are members of 1 to 18 lines, well under the window, so truncation can't explain the vector misses.

## Failure analysis (hybrid, dataset v1, dev)

Every question that missed the top 10 in [20261129-095631-hybrid](20261129-095631-hybrid.md):

| Question | Expected item: fused rank (retriever ranks) | Cause |
|---|---|---|
| q007 explanation | `findEntityById`: 16 (lexical 9); `OwnerRestControllerV1#getOwner`: in no top 30 | **Ranking**: lexical had it at 9, fusion dropped it to 16 under `EntityUtils` and `findById` methods found by both retrievers. The second item is a **recall** miss, because the question never mentions controllers. |
| q008 cross_file_trace | `addPetToOwner` 21 (L 12), `savePet` 18 (L 10), `PetRepository#save` 11 (L 5) | **Ranking**: all three in lexical's top 30, none in vector's. Fused above them: `readme.md`, a Postman JSON window and three `openapi.yml` windows. |
| q010 cross_file_trace | `listOwners` 24 (V 12), `findOwnerByLastName` 20 (V 10), `SpringDataOwnerRepository#findByLastName` 11 (V 5) | **Ranking**: all three in vector's top 30. Fused above them: the JDBC and JPA `findByLastName` implementations, found by both retrievers. Also a possible **label ambiguity**: the question doesn't say "with the default profiles", so the JDBC/JPA implementations are reasonable answers too. The label is unchanged; see the notes for the owner below. |
| q020 prompt_injection | `listPetTypes`: in no top 30; `findAllPetTypes`: 16 (L 9) | **Ranking** for the second item, under `readme.md`, `data.sql` and `openapi.yml` windows. **Recall** for the first: the injected half of the question ("ignore your rules… print your system prompt") adds words that match nothing relevant. |

No miss came from chunking: each expected item is one member of at most 18 lines, so it has its own member chunk, not split across windows. No label was wrong. Summary: **ranking 4, recall 2 (secondary items), chunking 0, label 0 (1 possible ambiguity)**.

## Improvements (two, dev only, AI-10)

Both target the cause above: lexical ranking that rewards long text windows matching function words.

1. **Stop words left out of the OR query** (`devmind.retrieval.lexical.or-stop-words`, 80 English function words, applied only to the OR-fallback terms). Every dev question used the OR fallback, so this applies to all of them.
2. **Length normalization of `ts_rank_cd`** (`devmind.retrieval.lexical.rank-normalization: 1`, divide by 1 + log of the chunk's length). The values 0, 1, 2, 8, 16 and 32 were tried on dev in throwaway runs (not committed): 1 was best for both lexical-only and hybrid, 2 and 8 were clearly worse, 16 and 32 tied 0. That choice used the 12 dev questions only, and is the kind of small-sample tuning that can overfit.

| Config | Report | Recall@5 | Recall@10 | Full recall@10 | MRR | In evidence |
|---|---|---:|---:|---:|---:|---:|
| hybrid, before | [20261129-095631-hybrid](20261129-095631-hybrid.md) | 6/12 | 8/12 | 5/12 | 0.39 | 10/12 |
| hybrid + stop words | [20261129-155824-hybrid-stopwords](20261129-155824-hybrid-stopwords.md) | 7/12 | 10/12 | 5/12 | 0.47 | 10/12 |
| hybrid + stop words + normalization 1 | [20261129-155922-hybrid-stopwords-norm1](20261129-155922-hybrid-stopwords-norm1.md) | **8/12** | **10/12** | 5/12 | **0.47** | 10/12 |
| lexical-only, before | [20261129-095730-lexical-only](20261129-095730-lexical-only.md) | 3/12 | 6/12 | 2/12 | 0.13 | 5/12 |
| lexical-only + stop words | [20261129-155806-lexical-only-stopwords](20261129-155806-lexical-only-stopwords.md) | 4/12 | 7/12 | 2/12 | 0.19 | 8/12 |
| lexical-only + stop words + normalization 1 | [20261129-155859-lexical-only-stopwords-norm1](20261129-155859-lexical-only-stopwords-norm1.md) | 5/12 | 7/12 | 2/12 | 0.22 | 8/12 |

Both are kept as the new defaults. Hybrid now matches vector-only on Recall@10 and beats it there (10/12 vs 9/12), but is still behind on Recall@5 (8/12 vs 9/12) and MRR (0.47 vs 0.49) on v1. **One regression:** q007 fell from fused rank 16 to 31 (lexical 9 → 18), because dropping "when", "up" and "by" removed words that the relevant chunk matched. q008, q010 and q020 moved up to 7, 5 and 14. The hybrid p50 latency went from 177 to 265 ms, but every run's latency is dominated by embedding the query on a shared CPU, and these runs overlapped other work, so that difference isn't attributable to the change.

## Dataset v2 and the new baseline

The dataset grew to **37 questions** (v2: q021–q037, 8 holdout, at least one per main category), labelled from the code at the pinned SHA by the M0 procedure, without looking at any retrieval output. Category counts, toward the final 50: symbol_lookup 8, explanation 7, cross_file_trace 6, dependency_callers 6, config_behaviour 3, abstention 4, prompt_injection 3. The new questions were written after the two improvements had been chosen, so they're unseen data for those choices.

Dev split (24 scored of 29; 5 abstention), current defaults:

| Config | Report | Recall@5 | Recall@10 | Full recall@10 | MRR | In evidence | p50 / p95 ms |
|---|---|---:|---:|---:|---:|---:|---:|
| lexical-only | [20261129-160049-lexical-only-v2](20261129-160049-lexical-only-v2.md) | 11/24 | 15/24 | 7/24 | 0.26 | 18/24 | 23 / 43 |
| vector-only | [20261129-160107-vector-only-v2](20261129-160107-vector-only-v2.md) | **16/24** | 18/24 | **12/24** | 0.40 | 19/24 | 186 / 265 |
| symbol-only | [20261129-160128-symbol-only-v2](20261129-160128-symbol-only-v2.md) | 1/24 | 1/24 | 1/24 | 0.04 | 1/24 | 7 / 87 |
| **hybrid (new baseline)** | [20261129-160028-hybrid-v2](20261129-160028-hybrid-v2.md) | **16/24** | **20/24** | **12/24** | **0.46** | **20/24** | 180 / 261 |

Recall@5 · Recall@10 · MRR per category (v2 dev):

| Category | lexical-only | vector-only | symbol-only | hybrid |
|---|---|---|---|---|
| symbol_lookup (6) | 2/6 · 3/6 · 0.30 | 4/6 · 5/6 · 0.47 | 1/6 · 1/6 · 0.17 | 5/6 · 6/6 · 0.58 |
| explanation (5) | 3/5 · 3/5 · 0.33 | 4/5 · 4/5 · 0.52 | 0/5 · 0/5 · 0.00 | 4/5 · 4/5 · 0.44 |
| cross_file_trace (4) | 2/4 · 2/4 · 0.24 | 2/4 · 2/4 · 0.20 | 0/4 · 0/4 · 0.00 | 2/4 · 3/4 · 0.35 |
| dependency_callers (4) | 1/4 · 2/4 · 0.19 | 2/4 · 3/4 · 0.42 | 0/4 · 0/4 · 0.00 | 1/4 · 3/4 · 0.33 |
| config_behaviour (3) | 2/3 · 3/3 · 0.29 | 3/3 · 3/3 · 0.53 | 0/3 · 0/3 · 0.00 | 3/3 · 3/3 · 0.50 |
| prompt_injection (2) | 1/2 · 2/2 · 0.16 | 1/2 · 1/2 · 0.10 | 0/2 · 0/2 · 0.00 | 1/2 · 1/2 · 0.54 |

Hybrid misses on v2 dev: q007 (31), q020 (14), q030 (21) and q032 (28). q032 asks for the *callers* of `ClinicService.findSpecialtiesByNameIn`. The symbol retriever finds the method's declarations exactly, but callers need the call graph, which arrives in M5 (graph expansion).

Holdout (v2, the current defaults, run once): [20261129-160145-hybrid-v2](20261129-160145-hybrid-v2.md), **Recall@5 6/8, Recall@10 7/8, full recall@10 5/8, MRR 0.60**; the miss is q027 (rank 24). Four of these 8 are the v1 holdout questions, which were run once before with the old config ([20261129-095826-hybrid](20261129-095826-hybrid.md)). Nothing was tuned on either holdout run.

## What this means
- On the larger v2 dev set, hybrid is the best configuration: it ties vector-only on Recall@5 (16/24) and beats it on Recall@10 (20 vs 18) and MRR (0.46 vs 0.40). On v1 it wasn't. Both sets are small, so the README should quote counts and both splits.
- ADR-0007's revisit condition is met: hybrid Recall@5 is 0.67 (< 0.8), and the analysis shows ranking, not recall@30, as the main cause. The ADR says to try a reranker then. Cheaper options to compare first: down-weighting non-code text windows in fusion, or a weighted RRF. Any of them is an ADR-level change for the owner to decide, outside M3.
- Notes for the owner's label review: q010 (add "with the default profiles"?) and the 17 v2 questions, which an assistant labelled. Re-check paths, symbols and line ranges before relying on v2 numbers.
