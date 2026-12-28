# DevMind AI — Instructions for AI coding assistants

Read these before writing code. They're binding and win over general habits:
1. [docs/PLAN.md](docs/PLAN.md): current milestone and scope. **Don't build anything outside the current milestone.**
2. [docs/coding-standards.md](docs/coding-standards.md): rules with IDs. Cite IDs in commit messages when relevant.
3. [docs/architecture.md](docs/architecture.md) and [docs/adr/](docs/adr/README.md): design. Don't contradict an accepted ADR. Propose a new ADR instead.

## Current milestone
M5 (dependency graph & change impact). M4 closed 2026-12-15 (tag `m4`), M3 on 2026-11-29 (tag `m3`), M2 on 2026-11-20 (tag `m2`), M1 on 2026-11-15 (tag `m1`), M0 on 2026-11-07 (tag `m0`). Update this line when a milestone tag is created.

## Non-negotiables (summary; details in coding-standards.md)
- Deterministic code computes facts; LLM output is untrusted until validated (GEN-1, AI-3).
- Module boundaries: only top-level module packages are public; never import `..internal..` across modules (ARCH-2).
- Spring AI / provider SDK types only in `com.devmind.ai.internal` (ARCH-8).
- Every project-scoped service method calls `ProjectAccessPolicy` first; non-owners get 404 (SEC-1, API-8).
- Schema changes only via new Flyway migrations; never edit an applied one (DB-1).
- Code reads are revision-scoped (DB-7).
- Prompts are versioned files in `resources/prompts`, never inline strings (AI-1).
- Model cites evidence IDs only; the server resolves and validates (AI-5).
- Tests: no network, no real models, Testcontainers Postgres with pgvector, no H2 (AI-11, TEST-4/5).
- No Lombok, no field injection, no `LocalDateTime` in persistence/APIs, no shell execution (JAVA-5/6/9, SEC-4).
- Never log source code, prompts, model output or secrets (OBS-3).

## Commands
Docker Desktop must be running for backend tests (Testcontainers) and for compose. Node version: `frontend/.nvmrc`.

Backend (`cd backend`):
- `./mvnw verify`: compile (Error Prone + NullAway), all tests, Spotless, Checkstyle, Modernizer, JaCoCo. CI runs exactly this. Use `./mvnw clean verify` as the final check, so stale `target/` output can't hide a missing file.
- `./mvnw spotless:apply`: format Java.
- `./mvnw -q test -Dtest=OpenApiContractTest -DupdateOpenApi=true`: regenerate `backend/openapi.json` after an API change, then regenerate the frontend types.

Frontend (`cd frontend`, after `npm ci`):
- `npm run api:types`: regenerate `src/app/core/api/schema.d.ts` from `backend/openapi.json`. CI fails if it's stale.
- `npm run format` / `npm run format:check`, `npm run lint`, `npm test -- --watch=false`, `npm run build`.

Run locally (dev, live reload):
- Database only: `docker compose --env-file deploy/.env -f deploy/compose.yaml up db`.
- Backend: `cd backend && ./mvnw spring-boot:run -Dspring-boot.run.profiles=local`, with `DB_PASSWORD` and `DEVMIND_SEED_PASSWORD` set in the shell (same values as `deploy/.env`).
- Frontend: `cd frontend && npm start`, then http://localhost:4200 (proxies `/api` to :8080). Log in as `demo@devmind.local`.

Whole stack (demo): `cp deploy/.env.example deploy/.env`, set both passwords, then `docker compose --env-file deploy/.env -f deploy/compose.yaml up --build` and open http://localhost:8088. Changing `DB_PASSWORD` later needs `down -v` (wipes data).
To index the local evaluation targets from the stack, add `-f deploy/compose.targets.yaml`: it mounts `D:/dev/targets` read-only at `/targets` (LOCAL paths are then `/targets/...`). Don't run the `local` backend against the compose DB at the same time: both claim jobs, and each allows only its own roots.

Eval (retrieval, M3): with the database up, the target indexed or indexable from `D:/dev/targets`, Ollama running, and nothing else running the `local` backend (both would claim jobs):
`cd backend && ./mvnw -q spring-boot:run "-Dspring-boot.run.profiles=local,eval" "-Dspring-boot.run.arguments=--devmind.evaluation.project-id=<project UUID> --devmind.evaluation.config-name=hybrid --devmind.evaluation.split=dev"`, with `DB_PASSWORD` and `DEVMIND_SEED_PASSWORD` set. It runs as `demo@devmind.local` (owner of the project), indexes any dataset commit that's missing, writes `evaluation/reports/<UTC>-<config-name>.{json,md}` plus an `evaluation_run` row, and exits (1 if a retriever failed). Experiment A adds `--devmind.retrieval.retrievers=LEXICAL` (or `VECTOR`, `SYMBOL`); any `devmind.retrieval.*` default can be overridden the same way, and the report records the full config. Splits: `dev`, `holdout` (never tune on it), `all`.

Eval (Q&A, M4): the same command plus `--devmind.evaluation.mode=qa` (e.g. `--devmind.evaluation.config-name=hybrid-qa`). It answers every question of the split through the chat path without storing conversations, and writes `<UTC>-<config-name>.{json,md}`, a `.review.yaml` with empty scores, and an `evaluation_run` row. It exits 1 if a retriever or the model failed on some question. Model answers are cached in `evaluation/.cache/llm/` (git-ignored, never commit it), so a rerun with unchanged prompts makes no model calls. `--devmind.ai.response-cache.mode=read-only` replays without storing, and `off` always calls the model. After filling in the review file, run `--devmind.evaluation.mode=qa-review-summary --devmind.evaluation.review-file=../evaluation/reports/<UTC>-<config-name>.review.yaml` (no project ID needed). It writes `<UTC>-<config-name>.review.md` next to the report and never overwrites one.

Impact ground truth (M5): `evaluation/impact/record.ps1 -TargetPath <clean clone> -Sha <pinned SHA> [-Offline] [-Only <NN>]` applies each `evaluation/impact/petclinic-rest/NN-*.patch`, runs the target's tests and rewrites `NN-*.failing.txt`. Use a scratch clone (`git clone D:/dev/targets/spring-petclinic-rest <dir>`): the script checks out the SHA and cleans untracked files between patches. About 1 min per patch.

Eval (impact, M5): first make the head commits, `evaluation/impact/prepare-heads.ps1 -TargetPath D:/dev/targets/spring-petclinic-rest -Sha <baseRevision> -Check evaluation/datasets/impact-petclinic-rest.yaml`. It only adds `refs/devmind-impact/iNN` (git plumbing: no checkout, working tree untouched), and the SHAs are deterministic. Then the Q&A eval command with `--devmind.evaluation.mode=impact --devmind.evaluation.dataset=../evaluation/datasets/impact-petclinic-rest.yaml --devmind.evaluation.config-name=impact`. It indexes the base and any missing head, analyzes each base…head (an analysis already done for the pair is reused), and writes `<UTC>-impact.{json,md}`, a `.review.yaml` listing every finding, and an `evaluation_run` row. It exits 1 if an analysis failed. Fill in `actionable` and `relevant`, then run `--devmind.evaluation.mode=impact-review-summary --devmind.evaluation.review-file=../evaluation/reports/<UTC>-impact.review.yaml`.

## When unsure
Stop and ask, or write the question in `docs/devlog.md`.

## Workflow (solo mode)
- Commits go straight to `main`: no branches, PRs or rulesets until a collaborator joins (see the solo-mode note under coding-standards GIT).
- AI assistants never run `git commit`/`push`/tag or rewrite history. Suggest the commands and a message; the owner commits.
- No AI attribution trailers in commits.
- Models are local-only (Ollama) in v1 ([ADR-0006](docs/adr/0006-ai-provider-port.md)). Don't add steps that need a hosted API key or spending cap. Don't guess on security, schema or public module APIs.
