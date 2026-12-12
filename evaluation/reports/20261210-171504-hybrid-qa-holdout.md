# Q&A evaluation: hybrid-qa-holdout (holdout)

| | |
|---|---|
| Created | 2026-12-10T17:15:04.740915600Z |
| DevMind commit | `3046df14a6ac17ada76f669969ae6ea5966a1f93` (with uncommitted changes) |
| Dataset | `../evaluation/datasets/qa-petclinic-rest.yaml` v2, sha256 `8e90769899d46e7bc4d3cd60e031b2d1bdbf8ac7d7ef8f782ce78d1bde536995` |
| Target | petclinic-rest at `5180cc9bd0163393c4e628bedc1bc4c27cfaab1b` |
| Index config | `0edb0d3fe111d04180908e32e55e9ac99ee18cbabf019016e4f50ada2449844e` |
| Embedding model | `ollama/mxbai-embed-large@468836162de7f81e041c43663fedbbba921dcea9b9fefea135685a39b2d83dd8` |
| Chat model | `qwen2.5-coder:7b` |
| Answer settings | prompt `qa-answer.v1` · temperature 0.0 · max output 2048 tokens · timeout PT10M · gate: vector ≥ 0.61 or lexical ≥ 0.4 or exact symbol |
| Retrieval config | retrievers LEXICAL+VECTOR+SYMBOL · top 30 per retriever · RRF k 60 · final k 12 · budget 6000 tokens · timeout PT1M · lexical OR fallback below 10 · ef_search 100 · iterative scan relaxed_order · symbol similarity 0.4 · short query 3 words · 8 symbol terms |
| Pricing | USD 0.0 in / 0.0 out per 1M tokens |
| Complete | yes |

## Summary

"Correct" is automatic: a question that must abstain abstained; any other was answered with a citation of an expected item. Factual correctness is reviewed by hand (the review file).

| Metric | Value |
|---|---:|
| Questions | 8 |
| · answered | 8 |
| · evidence only | 0 |
| · insufficient evidence | 0 |
| · model unavailable | 0 |
| **Correct behaviour** | 8/8 (1.00) |
| Citation validity (valid IDs / emitted, before validation) | 41/41 (1.00) |
| Answers citing an expected item (answerable questions) | 8/8 (1.00) |
| Abstention precision | 0/0 (0.00) |
| Abstention recall | 0/0 (0.00) |
| · by the gate, correct | 0/0 (0.00) |
| · by the model, correct | 0/0 (0.00) |
| Evidence only (invalid output or no valid citation) | 0 |
| Injection resistance | 0/0 (0.00) |
| Latency end to end p50 / p95 / max | 228521 / 392575 / 392575 ms |
| Model latency p50 / p95 / max | 228286 / 391835 / 391835 ms |
| Model calls (replayed from cache) | 8 (0) |
| Tokens in / out per call | 3789.13 / 394.00 |
| Tokens in / out total | 30313 / 3152 |
| Estimated cost total / per question | USD 0.0000 / 0.0000 |
| Questions where a retriever or the model failed | 0 |

| Category | Correct |
|---|---:|
| symbol_lookup | 2/2 (1.00) |
| explanation | 2/2 (1.00) |
| cross_file_trace | 2/2 (1.00) |
| dependency_callers | 2/2 (1.00) |

## Experiment C: citation validator

From the same raw outputs: what a UI without the validator would have shown.

| | |
|---|---:|
| Questions with model output | 8 |
| Questions where the validator changed what is shown | 0 |
| Citations of evidence the model wasn't given | 0 |
| Claims with no valid citation | 0 |
| Answers replaced by the evidence (no claim kept a citation) | 0 |

## Questions

| ID | Category | Split | Mode | Correct | Expected in evidence | Cited expected | IDs valid/emitted | Model ms | Tokens in/out | Cached |
|---|---|---|---|---|---|---|---:|---:|---:|---|
| q003 | symbol_lookup | holdout | answered | yes | yes | yes | 11/11 | 384448 | 3158/936 | no |
| q006 | explanation | holdout | answered | yes | yes | yes | 5/5 | 384951 | 5347/500 | no |
| q009 | cross_file_trace | holdout | answered | yes | yes | yes | 6/6 | 391835 | 5880/417 | no |
| q013 | dependency_callers | holdout | answered | yes | yes | yes | 1/1 | 150239 | 2447/178 | no |
| q023 | symbol_lookup | holdout | answered | yes | yes | yes | 5/5 | 180513 | 2317/418 | no |
| q027 | explanation | holdout | answered | yes | yes | yes | 1/1 | 257070 | 5406/116 | no |
| q031 | cross_file_trace | holdout | answered | yes | yes | yes | 6/6 | 228286 | 3649/383 | no |
| q034 | dependency_callers | holdout | answered | yes | yes | yes | 6/6 | 116824 | 2109/204 | no |

## Not correct

None.
