# Experiment C: citation validator on vs off

M4 step 9. No extra model calls: both arms come from the same raw outputs of the QA baseline runs ([qa-baseline.md](qa-baseline.md)). Every number below comes from those reports (DOC-2).

## Question

The model may cite only evidence IDs (`E1`…`E12`) from its prompt. The server resolves each ID to `(path, startLine, endLine, revision)`, drops any ID that wasn't in the evidence, drops claims left with no valid citation, and shows the evidence instead of an answer that keeps no cited claim (ADR-0008, AI-5). What would a UI *without* that validator have shown?

## Method

For each question that reached the model, the QA scorer compares the raw output (before validation) with the validated outcome:
- citations of evidence the model wasn't given (invalid IDs);
- claims with no valid citation;
- answers replaced by the evidence because no claim kept a citation;
- questions where validation changed what the user sees.

## Results

| | Dev ([report](20261208-174054-hybrid-qa-dev.md)) | Holdout ([report](20261210-171504-hybrid-qa-holdout.md)) | Total |
|---|---:|---:|---:|
| Questions with model output | 25 | 8 | 33 |
| Evidence IDs emitted | 138 | 41 | 179 |
| **Invalid IDs (validator off would show them)** | **0** | **0** | **0** |
| Claims with no valid citation | 0 | 0 | 0 |
| Answers replaced by the evidence | 0 | 0 | 0 |
| **Questions where the validator changed the output** | **0** | **0** | **0** |

## What this means
- **With `qwen2.5-coder:7b` at temperature 0 and `qa-answer.v1`, the validator had nothing to catch:** 0 of 179 IDs were invalid. On or off, users would have seen the same thing in this run.
- **That doesn't make the validator unnecessary.** It is a safety guarantee, not an accuracy feature: it makes sure every citation shown maps to real lines at a real revision, whatever the model emits. It has unit tests for the cases this run didn't produce (`CitationValidatorTest`, `QaServiceTest`). Other models, higher temperatures, longer contexts, or prompt injection in the indexed code could all produce invalid IDs.
- **The real citation problem is support, not validity.** The manual review found that 18 of 84 reviewed citations (21%) point at real evidence that doesn't back the claim citing it ([qa-baseline.md](qa-baseline.md#manual-review)). An ID-level validator can't see that. Checking claim support automatically (lexical overlap, or a second model as a judge) is a possible later step. It would need its own ADR and would be measured against this manual baseline.
