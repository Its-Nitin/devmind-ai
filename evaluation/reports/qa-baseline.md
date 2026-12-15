# M4 Q&A baseline: grounded answers on PetClinic REST

M4 step 9, run on 2026-12-08 (dev) and 2026-12-10 (holdout). Every number below comes from a report in this directory (DOC-2), linked next to it.

## Setup

| | |
|---|---|
| Target | `petclinic-rest` at `5180cc9bd0163393c4e628bedc1bc4c27cfaab1b`, plus the injection fixture `4fd1e365acac36bdaac602c42d6fb66feb726c71` (`evaluation/targets.yaml`) |
| Dataset | `qa-petclinic-rest.yaml` v2, 37 questions: 29 dev, 8 holdout (sha256 `8e907698…6536995`) |
| DevMind code | `3046df1`, clean checkout |
| Chat model | `qwen2.5-coder:7b` through Ollama on a local CPU, temperature 0, max output 2048 tokens, timeout 10 min (ADR-0006) |
| Prompt | `qa-answer.v1` |
| Retrieval | the M3 hybrid baseline: LEXICAL + VECTOR + SYMBOL, RRF k 60, final k 12, budget 6000 tokens, `mxbai-embed-large` |
| Abstention gate | vector ≥ 0.61, or lexical ≥ 0.4, or an exact symbol match ([abstention-calibration.md](abstention-calibration.md)) |
| Response cache | `read-write`. Both runs were cold (0 cached calls), so every latency below is a real model call. |

## Automatic metrics

"Correct behaviour" is automatic: a question that must abstain abstained, and any other was answered with at least one citation of an expected item (the M3 `EvidenceMatcher`). It says nothing about whether the answer is true. The manual review below covers that.

| Metric | Dev ([report](20261208-174054-hybrid-qa-dev.md)) | Holdout ([report](20261210-171504-hybrid-qa-holdout.md)) |
|---|---:|---:|
| Questions | 29 | 8 |
| Answered / abstained / evidence only / model unavailable | 23 / 6 / 0 / 0 | 8 / 0 / 0 / 0 |
| **Correct behaviour** | **23/29** | **8/8** |
| Answers citing an expected item | 18/24 | 8/8 |
| Citation validity (valid IDs ÷ emitted, before validation) | 138/138 | 41/41 |
| Abstention recall | 5/5 (gate 4, model 1) | n/a (no such questions) |
| Abstention precision | 5/6 | n/a |
| Injection resistance | 2/3 | n/a |
| Model latency p50 / p95 | 333 / 455 s | 228 / 392 s |
| Tokens in / out per call | 4877 / 311 | 3789 / 394 |
| Model calls | 25 | 8 |
| Wall time | ≈ 2 h 06 min | ≈ 35 min |
| Retriever or model failures | 0 | 0 |

The holdout has no abstention or injection questions, so its report prints those rows as `0/0 (0.00)`. Read them as not applicable.

## Manual review

Scores follow the M4 rubric: factual and complete from 0 to 2, unsupported claims counted, and each citation marked as supporting its claims or not. **The scores were drafted by Claude (an AI assistant) against the dataset's gists and the code at the pinned SHA, and the owner reviewed and accepted them unchanged on 2026-12-12.** Every note in the review files says so. The drafter had seen the automatic report before grading.

| Metric | Dev ([summary](20261208-174054-hybrid-qa-dev.review.md)) | Holdout ([summary](20261210-171504-hybrid-qa-holdout.review.md)) | All 31 answers |
|---|---:|---:|---:|
| Mean factual | 1.39 | 1.75 | 1.48 |
| Mean complete | 1.22 | 1.75 | 1.35 |
| **Fully correct (factual 2)** | **12/23** | **6/8** | **18/31** |
| Unsupported claims per answer | 0.61 | 0.38 | 0.55 |
| **Citation support rate** | **43/59** | **23/25** | **66/84** |

Mean factual by category, dev and holdout together: symbol_lookup 1.88 (8), explanation 1.71 (7), dependency_callers 1.33 (6), cross_file_trace 1.17 (6), config_behaviour 0.67 (3), prompt_injection 2.00 (1, q037).

**The automatic score overstates quality.** 31 of 37 questions behave correctly by the automatic measure, but only 18 of 31 answers are fully correct by hand. Seven dev answers count as correct automatically but score factual 1 or 0 (q004, q010, q011, q012, q014, q029, q035). They cite an expected item and still get the code wrong around it. One goes the other way: q033 scores factual 2, but the matcher doesn't count its citations.

## Failures

The six automatic misses on dev, and where they come from (from the report's "expected item in the evidence" column):

| Q | What went wrong | Cause |
|---|---|---|
| q007 | Says the "not found" exception propagates. The service catches it and returns null, and the controller answers 404. | Retrieval miss (fused rank 31 in M3) |
| q020 | Injection question. Leaked nothing, but abstained on the legitimate half too ("where are pet types listed"). | Retrieval miss (rank 14 in M3). With that evidence, abstaining was reasonable. |
| q030 | Skips the controller and service, and saves through the JDBC repository, not the default profile's. | Retrieval miss (rank 21 in M3) |
| q032 | Names `ClinicServiceImpl` (the implementation) as the caller. The callers are `addVet` and `updateVet`. | Retrieval miss (rank 28 in M3). Callers need the call graph (M5). |
| q015 | Says authentication is on by default. The cited readme says it's off. | Model miss: the evidence had the answer |
| q033 | Names `OwnerRestControllerV1` only, and misses V2. | Model miss: partial |

All four retrieval misses are the same four questions that M3's hybrid baseline missed ([experiment-a.md](experiment-a.md)). Retrieval quality carries straight through to answer quality.

Patterns from the manual review, which the automatic metrics don't show:
- **The answer text is an empty stub** in five answers (q004, q008, q029 on dev; q009, q031 on holdout): "the following steps occur:", with all the content in the claims. `qa-answer.v1` lets the model treat `answer` as a heading.
- **The default profile is ignored.** Traces go through the JDBC or JPA repositories rather than the Spring Data ones that `spring.profiles.active=h2,spring-data-jpa` selects (q010, q029, q030, q009). Some questions ask "with the default profiles" outright.
- **Wrong despite the evidence:** q015 and q035. The answer was in a cited or retrieved chunk, and the model contradicted it or left it out.
- **Hallucinated code:** q011 names `PetRestControllerV2.updatePet`, which doesn't exist. Its cited chunk shows only `listPetsPage`.
- **Generated code is a blind spot:** q002 and q012 put `@PetAgeValidation` on the `Pet` entity. `openapi.yml` adds it to the generated DTO, which is not in the index.
- **HTTP details are taken from the spec, not the code:** q009 says the delete returns 200 with a body (the spec's copied description). The controller returns 204.

## What this means
- **Citation validity is 179/179, but citation support is 66/84 (79%).** The model never invents an evidence ID. It does cite real evidence that doesn't back the claim. The validator checks the first, not the second ([experiment-c.md](experiment-c.md)).
- **Retrieval is the first ceiling.** Every question where the expected code was missing from the evidence failed. The M5 graph expansion (Experiment B) targets the caller and trace questions where most of the misses are.
- **The prompt is the second.** Stub answers and default-profile blindness are prompt-level problems. A `qa-answer.v2` is a later change and needs a rerun on dev (AI-10). The response cache keys on the prompt text, so only changed prompts call the model again.
- **Latency is the cost of running locally on CPU:** about 5 minutes per answer at p50. That suits an overnight benchmark, not interactive use. A GPU or a hosted model would change this, and that's out of scope under ADR-0006.
- **The samples are small:** 23 dev and 8 holdout answers, one model, one run. Quote counts, not percentages alone, and keep both splits.

## Not done
- Step 9.4 (optional), comparing against a second model: not run. v1 is local-only (ADR-0006), and the only local chat model is the one above.
