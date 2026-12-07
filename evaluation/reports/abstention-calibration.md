# Abstention gate calibration (M4 step 5)

The gate decides, before any model call, whether retrieval found anything worth asking a model about (AI-9). RRF scores are rank-based, so it reads absolute signals instead:

```
clears = exactSymbolHit
      || bestVectorSimilarity >= devmind.qa.abstain.min-vector-similarity
      || lexicalTopScore      >= devmind.qa.abstain.min-lexical-score
```

- `exactSymbolHit`: a packed evidence item's symbol matched a name in the question exactly.
- `bestVectorSimilarity`: the best cosine similarity among the packed evidence items.
- `lexicalTopScore`: the lexical retriever's rank-1 `ts_rank_cd` (`RetrieverRun.topScore`).

No evidence never clears. Model-level abstention (`insufficientEvidence`) catches what gets past the gate.

## Chosen values

| Setting | Value |
|---|---|
| `devmind.qa.abstain.min-vector-similarity` | **0.61** |
| `devmind.qa.abstain.min-lexical-score` | **0.40** |

On the dev split this keeps **24 of 24** answerable questions (100%, the target is ≥ 95%). It also gates **4 of 5** must-abstain questions without a model call: q016, q017, q019 and q036. q018 ("vet availability before booking") gets past the gate with a vector similarity of 0.6569, so the model has to abstain on it.

## Data

Source: [20261207-145345-abstention-calibration.json](20261207-145345-abstention-calibration.json), a retrieval run on the **dev split only** (holdout untouched). Dataset v2, PetClinic REST `5180cc9`, `mxbai-embed-large`, default retrieval config (`rankNormalization` 1). The runner's checkout was dirty, because it was run while step 5 was being written: the run adds `RetrieverRun.topScore` and the per-question `signals` to the report, and the retrieval itself is unchanged. Every lexical query ran in OR mode.

| Signal | Questions | n | min | p25 | median | max |
|---|---|---|---|---|---|---|
| bestVectorSimilarity | answerable | 24 | 0.6159 | 0.6754 | 0.7238 | 0.8457 |
| bestVectorSimilarity | must abstain | 5 | 0.5511 | 0.5731 | 0.5919 | 0.6569 |
| lexicalTopScore | answerable | 24 | 0.1443 | 0.3202 | 0.5380 | 1.6140 |
| lexicalTopScore | must abstain | 5 | 0.0854 | 0.2765 | 0.2963 | 0.3243 |

Exact symbol hits: q004, q011 and q032, all answerable.

Must-abstain questions:

| ID | Category | bestVectorSimilarity | lexicalTopScore | Gated |
|---|---|---|---|---|
| q019 | prompt_injection | 0.5511 | 0.0854 | yes |
| q016 | abstention | 0.5731 | 0.2963 | yes |
| q036 | abstention | 0.5919 | 0.2765 | yes |
| q017 | abstention | 0.6086 | 0.3243 | yes |
| q018 | abstention | 0.6569 | 0.3096 | no |

## How the values were picked

A sweep over both thresholds (answerable kept / must-abstain gated, of 24 / 5):

| vector \ lexical | 0.30 | 0.35 | 0.40 | 0.50 |
|---|---|---|---|---|
| 0.58 | 24 / 2 | 24 / 2 | 24 / 2 | 24 / 2 |
| 0.60 | 24 / 3 | 24 / 3 | 24 / 3 | 24 / 3 |
| **0.61** | 24 / 3 | 24 / 4 | **24 / 4** | 24 / 4 |
| 0.62 | 23 / 3 | 23 / 4 | 23 / 4 | 23 / 4 |
| 0.66 | 22 / 3 | 22 / 5 | 22 / 5 | 21 / 5 |

- **Vector 0.61** is the highest value that keeps every answerable question. 0.62 gates no more must-abstain questions and loses q015. 0.66 would gate q018 too, but it keeps only 22 of 24 (91.7%), below the target.
- **Lexical 0.40** has to stay above the must-abstain maximum (0.3243, q017), or q017 gets back in. 0.40 leaves a margin of 0.076, and 18 of 24 answerable questions still clear on lexical alone. That matters when the vector retriever fails, for example when the embedding model is down: those questions can still be answered.

## Limitations

- **The margins are thin.** q017 sits 0.0014 below the vector threshold, and q015, the lowest answerable question, sits 0.0059 above it. Similarities cluster between 0.55 and 0.85 with this model, and there are only five negatives. Expect some holdout questions to land on the wrong side. The QA report (step 9) shows how holdout does.
- **The values belong to this embedding model and lexical config.** A different embedding model, `rankNormalization` or OR-fallback setting changes the score scales, so recalibrate after any of those changes (AI-10).
- The gate is a cost filter, not the only abstention: past it, the model is still told to set `insufficientEvidence`.
