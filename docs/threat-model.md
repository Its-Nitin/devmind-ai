# DevMind AI — Threat Model (v0)

Date: 2026-11-07, updated 2026-12-07 (M4 step 6: T20; T4, T6, T13 updated) · Method: STRIDE per trust boundary · Scope: v1 (M1–M6) · Status: v0. Update it in any PR that adds an input, an external call or a tool (SEC-11).

## 1. Assets
- Indexed source code (public repos in v1), embeddings, conversations, analysis reports
- User accounts and sessions
- Hosted LLM API key and spend budget. Not present in v1, which is local-only ([ADR-0006](adr/0006-ai-provider-port.md)); applies only if a hosted provider is configured.
- Host machine (filesystem outside allowed roots, CPU/RAM/disk)
- Integrity of answers and impact reports. A wrong answer that looks evidenced is a harm of its own, because users act on it.

## 2. Actors
- Authenticated user (may be curious about, or malicious toward, other users' projects)
- Anonymous internet user (if a demo is deployed)
- Malicious repository author (controls file names, contents, comments, history, `.gitattributes`, repo size)
- Third-party model provider (receives evidence snippets). Only if a hosted provider is configured; not in v1.
- Operator (trusted; runs the evaluation harness and mutation runs locally)

## 3. Trust boundaries & data flows
1. Browser ↔ Caddy (TLS) ↔ Spring API
2. API ↔ PostgreSQL
3. API ↔ local filesystem (allowed roots) / Git remotes (HTTPS)
4. API ↔ Ollama (localhost). Optional: hosted LLM (third party, data leaves the machine), not used in v1.
5. Repository content → prompts (untrusted data crossing into model context)
6. Model output → API → browser (untrusted output crossing back into the application and UI)

```mermaid
flowchart LR
  U[Browser] -- "TLS · session cookie + CSRF token (B1)" --> C[Caddy] --> A[Spring API]
  A -- "JDBC (B2)" --> DB[(PostgreSQL + pgvector)]
  A -- "read-only, allowed roots (B3)" --> FS[[Local repos]]
  A -- "JGit, HTTPS allow-list (B3)" --> G[(GitHub / GitLab)]
  A -- "evidence + question (B4, B5)" --> O[Ollama · localhost]
  A -. "optional, not in v1 · data leaves host" .-> H[Hosted LLM]
  O -- "untrusted JSON (B6)" --> A
  H -- "untrusted JSON (B6)" --> A
  A -- "validated answer + resolved citations (B6)" --> U
```

## 4. Threats
| ID | Threat | STRIDE | Entry point | Mitigation | Rules | Verified by |
|---|---|---|---|---|---|---|
| T1 | Path traversal / symlink escape reads files outside allowed root | I, T | local ingestion | lexical root check before touching the filesystem (so rejections don't reveal what exists outside), then `toRealPath()` + `startsWith(allowedRoot)`; the resolved Git dir and common dir (gitfile, worktree `commondir`) must be inside the root, hold no symlinks, and have no `objects/info/alternates`; files come from the commit's tree in the object DB, and symlink entries are skipped, never followed; allowed roots only from server config | SEC-2 | `LocalSourceTest$Confinement`: outside root, `..`, relative, gitfile out, alternates out, root symlink out, symlink in `.git` (M2) |
| T2 | SSRF / internal network access via repository URL | I | remote ingestion | HTTPS only, exact host allow-list, no IP literals, user-info, port, query or percent-encoding; no redirects at all; JGit isolated from the host's Git config and `GIT_*` env (`url.insteadOf` would bypass the allow-list) | SEC-3 | `RemoteUrlPolicyTest`, `SourceSnapshotServiceTest` (M2) |
| T3 | Resource exhaustion via huge repo, many files, giant files, deep history | D | ingestion | depth-1 bare clone for branches and tags (full history only for SHA refs until M5); no submodules, no checkout; clone wall-clock and size limits enforced mid-transfer; file-count limit; oversized files skipped by object header size without loading; one temp dir per clone, deleted on close and swept at startup | SEC-3, ERR-6 | `RemoteSourceTest`, `CloneGuardTest`, `CloneWorkspaceTest`, `LocalSourceTest$Contents` (M2) |
| T4 | Prompt injection via code/comments/README makes the model lie or leak instructions | T, I | prompt assembly | `<evidence>` delimiting, with `<evidence`/`</evidence` neutralized in every substituted value (content and question); evidence whose path or symbol holds `"`, `<`, `>` or a control character is left out of the prompt, so it can't add attributes to its tag; system rule that evidence is data, no variables in the system message, no tools in Q&A, output schema + citation validation | AI-5, AI-6, AI-7, AI-3 | injection benchmark cases q019/q020 (M4) |
| T5 | Secrets in a repo sent to the model provider or stored | I | ingestion → indexing | secret-file patterns (`.env*`, keys and key stores, `id_rsa*`, `credentials*` data files, `*.tfstate`) excluded before content is read; regex redaction before hashing and persistence: private-key blocks, AWS/GitHub/Slack/Google tokens, quoted values of secret-like names in any language, unquoted values in properties/YAML; line numbers preserved; redaction count per file and per revision. No entropy check (too noisy on code); a residual risk for secrets of no recognizable shape | SEC-5 | `SecretRedactorTest`, `PathRulesTest`, `SourcePipelineTest` (M2) |
| T6 | Cross-tenant access by guessing/reusing IDs | I, E | all project-scoped APIs | `ProjectAccessPolicy` first in every service method, UUID public IDs, 404 for non-owners; lookups by job ID resolve the job's project and check it, and answer exactly like a missing job (`job-not-found`) | SEC-1, API-5, API-8 | authz matrix test (M1→M6; `JobOwnerScoped`, `OwnerScopedCommand` and `RevisionScoped` from M2: a stranger gets `project-not-found` before any source or revision is read; `RevisionScopedCommand` from M3 for the retrieval debug POST and the M4 chat POST; `ConversationOwnerScoped` from M4: a conversation ID resolves to its user and project, and both are checked), TEST-9 |
| T7 | Command injection via model output or repo-derived arguments | E | subprocess/tooling | no shell; JGit in-process; `ProcessBuilder` arg lists with fixed executable and timeout | SEC-4 | arch test bans `Runtime.exec` (M1) |
| T8 | CSRF / session theft / fixation | S | browser | CSRF tokens (cookie token for SPA), `HttpOnly; Secure; SameSite=Lax` cookies, fixation protection, BCrypt/Argon2 | SEC-7 | security tests (M1) |
| T9 | LLM resource abuse: local CPU exhaustion in v1 (a ~4 min answer ties up the CPU); denial of wallet if a hosted provider is configured | D | chat, analysis | per-user rate limits, max output tokens, context budget, bounded concurrent model calls, abstain before calling the model; provider spending cap if hosted | SEC-8, AI-8, AI-9 | rate-limit test (M6) |
| T10 | XSS via rendered code or model output | T, E | Angular UI | render as text, CodeMirror only, no `bypassSecurityTrust*`/`innerHTML` | SEC-9, FE-12 | lint rule + test (M4) |
| T11 | Vulnerable dependencies | E | build | dependency scanning in CI | SEC-10 | CI job (M1) |
| T12 | Source/prompts/secrets leaked into logs or job errors | I | logging, job error details | no content logging outside `local` debug flag; sanitized `error_detail` | OBS-3, AI-13, ERR-5 | review + log test (M4) |
| T13 | **Citation spoofing:** model output cites an evidence ID it wasn't given, or one from another revision or project, so a fabricated claim looks evidenced | S, T | model output → API (B6) | citations resolved only against the evidence set of *this* request; unknown IDs dropped and counted; answers with no valid citation degrade to evidence-only | AI-3, AI-5, DB-7 | `CitationValidatorTest` (every branch: unknown and wrong-case IDs, duplicates, inline markers), `QaServiceTest` (an unknown ID is dropped and counted) + `devmind.citations.dropped` metric (M4) |
| T14 | **Git-config-driven execution:** a malicious repo's `.gitattributes` filters (smudge/clean), hooks or `core.fsmonitor` run commands at checkout | E | remote/local ingestion | JGit in-process only (no CLI `git`); never run hooks; read blobs from the object DB rather than doing a working-tree checkout with filters; remote clones are bare; JGit never looks up the host's system Git config, which on POSIX makes it run `git` | SEC-4, SEC-3 | `LocalSourceTest.neverRunsTheRepositorysFiltersOrHooks`: smudge/clean filter, `core.fsmonitor` and hooks configured → raw blobs, nothing executed, nothing checked out (M2) |
| T15 | **Operator-side code execution during evaluation:** M5 mutation runs execute the target repo's Maven build and tests, which is arbitrary code | E | eval harness (operator machine) | run only on pinned, reviewed SHAs from `evaluation/targets.yaml`; never as part of the server; never on user-submitted repos | — (ADR-0011) | documented procedure; harness refuses targets not in `targets.yaml` (M5) |
| T16 | **Stale-revision answers:** an answer mixes evidence from different commits, so the cited code doesn't match the revision the user asked about | T | retrieval | every code read is revision-scoped; responses echo the revision | DB-7, API-7 | `RetrieversTest`: lexical, vector and symbol retrieval over two indexed revisions return only the requested one's chunks; `IndexingServiceTest`: another project's revision is `revision-not-found`, an older index config is `revision-outdated` (M3) |
| T17 | **Model endpoint or model swap:** the embedding base URL points somewhere unintended, or a re-pulled tag puts different weights behind the same model name, so stored and query vectors stop being comparable and retrieval quietly degrades | T, I | API → Ollama (B4) | base URL only from server config (absolute `http`/`https`, no user info, query or fragment; never from a request); no redirects followed; the model's digest is read from Ollama and is part of the model's identity; vector length checked against the schema at startup and on every response; connect and read timeouts | SEC-3, SPRING-6, ERR-6, DB-10 | `OllamaEmbeddingAdapterTest`, `EmbeddingPropertiesTest` (M3) |
| T18 | **Retrieval query abuse:** the debug endpoint's free-text question reaches SQL (full-text and trigram queries), the embedding model, and returns source code; a crafted question could inject SQL, tie up the CPU, or read another project's code | T, D, I | API → PostgreSQL (B2), API → Ollama (B4) | owner check first (404 for others); the question is only ever a bound parameter; the OR-fallback terms are cut to `[a-z0-9]+` before they become `to_tsquery` operands; at most 2000 characters; one deadline for all retrievers (60 s) plus the same `statement_timeout` on each query; every read joins the requested revision; at most 40 lines per evidence item in the response; per-user rate limit in M6 | SEC-1, DB-5, ERR-6, DB-7, SEC-8 | `RetrievalControllerTest` (validation, 404), `AuthorizationMatrixTest` (`RevisionScopedCommand`), `RetrievalQueries.lexicalAny` rejects non-`[a-z0-9]` terms, `ParallelRetrievalTest` (deadline) (M3) |
| T19 | **Evaluation runner acting as a user:** the `eval` profile runs as a configured account and writes files, so a misconfigured run could read another user's project or overwrite reports | E, T | operator machine | eval profile only, never in the server (TEST-11); acts only through `ProjectAccessPolicy` as `owner-email`, whose project it must own; `UserDirectory` (lookup by email) has no endpoint; reports are created with `CREATE_NEW`, never overwritten; the DevMind checkout is read with JGit, no `git` CLI | SEC-1, SEC-4, ADR-0011 | `EvaluationProfileTest` (no eval bean outside `eval`), `RetrievalEvaluationTest` (M3), `QaEvaluationTest` (review summary never overwrites, M4) |
| T20 | **Chat endpoint abuse:** the question reaches retrieval (T18) and the chat model, answers and questions are stored, and a conversation ID could be guessed or reused across projects | T, D, I | API → Ollama (B4), model output → API (B6), PostgreSQL (B2) | owner check first; a conversation is found only by its UUID **and** the caller's user and project (404 `conversation-not-found` otherwise); question at most 2000 characters; abstain before the model when no evidence clears the gate (AI-9); max output tokens, temperature and timeout per call (AI-8); a model timeout or failure stores nothing and answers 503 with the evidence; stored answers hold only validated output and server-resolved citations; message content and model output are never logged (OBS-3); per-user rate limit and bounded concurrent model calls in M6 (T9) | SEC-1, API-8, AI-3, AI-5, AI-8, AI-9, OBS-3, SEC-8 | `QaServiceTest` (gated question makes no model call; foreign conversation 404; stranger gets `project-not-found` first; timeout stores nothing), `ChatControllerTest` (validation, 503 body), `AuthorizationMatrixTest` (M4) |
| T21 | **Evaluation response cache:** cached entries hold model output about the target repository on the operator's disk, and a stale or edited entry would be replayed into a report as if the model had said it | I, T | operator machine (eval profile) | cache bean wired only in the `eval` profile, so the server never replays or stores output; entries live in git-ignored `evaluation/.cache/llm/`, hold the parsed output but never the prompt, and are never logged (AI-13, OBS-3); the key covers model, temperature, effective budget, output type, schema, system and user text and the repair prompt version, and is repeated inside the entry, so an entry copied under another key is a miss; timeouts and errors aren't cached; a report marks every replayed call (`cached`) and a run can use `read-only` or `off`. Accepted: an operator who edits an entry can change a report, as they could edit the report itself | AI-11, AI-13, OBS-3, ADR-0006 | `CachingChatModelPortTest` (key pinned and sensitive to each input, foreign or unreadable entry is a miss, timeout not stored), `EvaluationProfileTest` (one chat port outside `eval`) |

Considered and closed by design: cross-tenant leakage through shared content-addressed blobs. Dedup is per project, not global ([ADR-0003](adr/0003-content-addressed-storage.md), option C rejected).

## 5. Assumptions
- v1 indexes only public repositories or local repositories owned by the operator.
- Single operator-managed deployment; no public sign-up.
- Ollama listens on localhost only and isn't exposed by Docker port mappings. The compose backend reaches the host's Ollama through `host.docker.internal`; nothing publishes Ollama's port.

## 6. Out of scope (v1)
Private repos and credentials, multi-tenant SaaS, executing target-repo code inside DevMind (the operator's eval mutation runs are covered by T15, outside the server).

## 7. Open questions
- ~~Does the hosted provider chosen in M0 step 4 retain inputs or train on them?~~ Resolved: no hosted provider in v1 (local-only, ADR-0006), so no evidence leaves the machine. Re-open if a hosted provider is configured.
- Is a per-project token budget needed in addition to per-user rate limits (T9)? Decide in M6.
- Do embeddings of redacted content still leak secret structure? Accept for v1; revisit if private repos come into scope.
