# Devlog

## 2026-11-07 — M0 (session 1)
- Did:
  - Repo bootstrapped locally: `git init` on `main`, `.gitattributes` / `.editorconfig` / `.gitignore` written before any commit; repo-local `core.autocrlf=false` (the system gitconfig sets `autocrlf=true`, which would override LF rules).
  - Targets cloned to `D:\dev\targets` and pinned on local `devmind-pinned` branches (`evaluation/targets.yaml`).
  - Benchmark seeded: 20 questions in `evaluation/datasets/qa-petclinic-rest.yaml`. The quota is met (4/3/3/3/2/3/2); holdout = q003, q006, q009, q013.
  - Content-borne injection fixture: branch `devmind-injection` (4fd1e36) and patch `evaluation/fixtures/0001-…patch`.
  - Threat model v0 (`docs/threat-model.md`), with 4 threats added beyond the seed list: T13 citation spoofing, T14 git filters/hooks, T15 operator-side code execution in mutation runs, T16 stale-revision answers.
  - M0 smoke scripts + 10 spot queries in `tools/m0-smoke/` (not run yet).
- Broke / surprised:
  - Toolchain is mostly missing: only Git 2.56 and winget are present. No JDK, Node, Docker, Ollama or gh.
  - **WSL2 can't start: CPU virtualization is disabled in firmware.** It must be enabled in BIOS/UEFI (Intel VT-x) and `wsl --install --no-distribution` run as Administrator before Docker Desktop will work.
  - Global git `user.name`/`user.email` are unset, so nothing is committed yet.
  - spring-petclinic-rest is **API-first**: controller interfaces (`OwnersApi`, …) and DTOs are generated from `openapi.yml` into `target/`. URL mappings and the only use of `@PetAgeValidation` (via `x-field-extra-annotation`) exist only in generated code or YAML. This is a real static-analysis blind spot; q012 tests it. Consider indexing `openapi.yml` as a config file.
  - `CallMonitoringAspect` is declared `@Aspect` but is never registered as a bean (no `@Component`, no config references it), so it looks inactive. It's a good candidate for a tricky explanation question among the remaining 30.
  - `spring-boot-starter-cache` is on the classpath but there's no `@EnableCaching`/`@Cacheable`, so "caching" is **not** a clean abstention topic.
  - The target clone uses CRLF in its working copy (system `autocrlf=true`). Line numbers are unaffected.
- Measured:
  - Git 2.56.0.windows.4. Other tool versions: pending install.
  - petclinic-rest @ 5180cc9: 109 Java files (22 under src/test), Spring Boot 4.1.2, Apache-2.0, no Lombok, MapStruct 1.6.3, openapi-generator 7.26.0. Test count/runtime: pending JDK.
  - petclinic-angular @ fba8956: MIT (package.json; no LICENSE file).
- Next:
  - Enable VT-x → WSL2 → install toolchain (step 1) → record versions here.
  - Set git identity → first commit → `gh repo create` (step 2).
  - Run target tests + mutation trial (steps 3.3–3.4).
  - Hosted LLM key + spending cap (step 4) → model smoke tests + embedding decision → ADR-0006 (step 5).
  - Second pass over the 20 questions in a fresh session (step 6.6).
  - Generalization repo: deferred (cut line #4) unless time allows.

## 2026-11-07 — M0 (session 2)
- Did:
  - Toolchain installed and verified: Temurin 25.0.5 LTS, Node 26.13.0 / npm 11.20.0, Docker 29.9.2 (Compose v5.6.1, WSL2 backend; `hello-world` OK), Ollama 0.40.15 (API OK), gh 2.103.3 (logged in as Its-Nitin), Git 2.56.0. VT-x enabled.
  - First commit `8fd8842` (docs + repo config); `git ls-files --eol` shows i/lf w/lf for all 34 text files.
- Decision: **local Ollama only, for chat as well as embeddings.** No hosted LLM account (no budget). M0 step 4 is skipped, and the hosted row in the step 5 table is N/A.
  - This is within ADR-0006: the chat provider is config-only, and the "Revisit when" clause allows going fully local. ADR-0006 gets an amendment in the step-5 PR, alongside the embedding choice.
  - Expected cost: slow CPU chat makes the 50-question × N-config eval long. Mitigations to evaluate in step 5: a smaller model (3B), a tighter context budget, overnight eval runs, and the planned response cache (reruns are free). Plan risk "Local LLM too slow" is now accepted rather than mitigated by hosted chat. The demo becomes a video plus a one-command local run (already the PLAN M6 fallback).
  - T9 (denial of wallet) mostly falls away. Local CPU exhaustion remains a DoS concern.
- Broke / surprised:
  - No `.wslconfig` at first, so Docker saw 16.6 GB RAM. Fixed: `memory=8GB, processors=4`, and Docker now reports 8.3 GB.
  - The first embedding timings were taken **on battery with the Balanced power plan**, about 8–25% slower. They were re-run plugged in with "Best performance", and only those numbers are used below.
  - Embedding on this CPU is much slower than assumed. Neither model meets the playbook's ≤ ~20 min per 5,000 chunks. Accepted, because embeddings are computed once per blob (ADR-0003). PetClinic (276 naive chunks) takes ~7 min with mxbai.
- Measured (step 5; Ollama 0.40.15, AC power, Best performance, 40-line naive chunks, batch 16):

| Model | Role | Dims | ms/chunk or median s | Gen tok/s | Valid JSON | Spot Recall@5 | Ollama ID |
|---|---|---|---|---|---|---|---|
| nomic-embed-text | embed | 768 | 742.5 ms (61.9 min / 5k) | – | – | 6/10 | 0a109f422b47 |
| mxbai-embed-large | embed | 1024 | 1558 ms (129.8 min / 5k) | – | – | 10/10 | 468836162de7 |
| qwen2.5-coder:7b | chat (local) | – | median 255.4 s (runs 255.4 / 252.3 / 270.1; warm-up 251.5) | 2.9–3.4 | 3/3 | – | dae161e27b0e |
| hosted | chat (hosted) | – | N/A (local-only decision) | – | – | – | – |

**Decision:** embedding = `mxbai-embed-large` (dims 1024, digest 468836162de7…). Chat for eval/demo = local `qwen2.5-coder:7b`. Reason: 10/10 vs 6/10 spot recall is decisive; local chat is the owner's $0 choice despite missing the 30 s bar about 8×. Recorded in ADR-0006; `architecture.md` §4.1 and the M3 migration snippet are updated to `vector(1024)`.
  - Chat bench input: 4,063 prompt tokens (num_ctx 8192, no truncation), about 115 output tokens. **Prompt processing dominates the time**: at ~3 tok/s, generation is only ~35–40 s of the ~255 s. So cutting the context budget is the biggest lever, more than a smaller output.
  - Answer quality: the script sends the first 11 files alphabetically (config, mappers, model), which contain **no** controllers. The model correctly answered `insufficientEvidence: true`, a good abstention. But it listed all 11 evidence IDs while saying none was relevant (over-citation). The M4 citation validator should treat "abstain + cite everything" as zero valid citations.

  - nomic misses: "add a visit for a pet" (returned entities instead of the controller), "pet-type delete cascade" (found the JPA/JDBC impls but not the active Spring Data one), "owners page by page", and "vet mapper" (tiny MapStruct interface).

## 2026-11-07 — M0 (session 2, cont.)
- Measured (step 3.3): petclinic-rest test suite at 5180cc9 on JDK 25: **248 tests, 19 classes, all pass, 56 s** (second run, warm cache). No JDK 21 fallback needed. At ~1 min per run, the 10–15 mutation runs in M5 take ~15 min total.
- Measured (step 3.4), mutation trial: flipping `isEmpty()` → `!isEmpty()` in `UserServiceImpl#saveUser` gave 1 failure + 4 errors, all of them user-creation tests: the controller test plus `shouldAddUser` in each of the 4 persistence-profile variants (H2 JDBC, HSQL JDBC, JPA, Spring Data JPA). ADR-0011's mutation ground truth is feasible.
  - Insight for M5: the service tests come from an abstract base class run once per persistence profile, so one change fans out to N test classes. Test-impact prediction must follow test inheritance (`extends AbstractUserServiceTests`), not just direct references, or recall will look bad for the wrong reason.
- Broke / surprised:
  - The first mutation attempt wasn't saved in the editor, so it ran 248/248 green against unchanged code. Lesson: check with `git diff` before trusting a "nothing failed" result.
  - Switching branches in the target clone under the new global `autocrlf=false` left `ClinicServiceImpl.java` with a CRLF↔LF-only diff on `devmind-pinned`. Restored with `git checkout --`. Always check `git status` in the target before a mutation run.

## 2026-11-07 — M0 benchmark second pass (step 6.6)
- Done by Claude with fresh eyes, using a review sheet that inlined each expected snippet. The owner looked through it but deferred the judgement, so this is **not an independent human review**; say so if the benchmark is cited. All 31 line ranges start and end on method/annotation boundaries.
- Fixed:
  - q004, q007, q014: notes said "either/any one is acceptable", which an automatic Recall@k matcher can't apply. Now the labelled location is the single expected item, and equivalents are "correct in an answer but don't count toward recall".
  - q006: "RFC 7807" → "RFC 9457 (formerly 7807)".
  - q018: added the second visit-creation path, `VisitRestControllerV1#addVisit`.
- Noted: smoke spot-query 1 ("adds a new visit for a pet") actually has two valid answers (`OwnerRestControllerV1#addVisitToOwner` and `VisitRestControllerV1#addVisit`). It doesn't change the M0 result: nomic's top 5 contained neither main class, and mxbai hit the expected one.

## 2026-11-07 — M0 closed
**Exit checklist** (PLAN M0 / playbook 8.1):
- [x] Toolchain verified (versions above)
- [x] Repo on GitHub (Its-Nitin/devmind-ai, public) with `.gitattributes`/`.editorconfig`/`.gitignore`; LF verified
- [x] Targets pinned in `evaluation/targets.yaml`; primary suite passes (248/248, 56 s); mutation trial recorded
- [~] Hosted LLM key + spending cap: **N/A**, local-only decision (ADR-0006)
- [x] Model measurements recorded; embedding model + dimension locked in ADR-0006 (`mxbai-embed-large`, 1024-d)
- [x] 20 labelled questions committed (quota met, 4 holdout, injection fixture committed)
- [x] `docs/threat-model.md` v0 committed
- [x] No product code written

**Summary:** the whole stack runs locally at $0. Retrieval quality looks promising (mxbai 10/10 on naive chunks). Speed is the constraint: ~1.6 s per embedded chunk and ~4.3 min per chat answer on this CPU.

**Deviations from the playbook:**
- Solo workflow: commits go straight to `main`, with no PRs or branch ruleset until a collaborator joins (overrides GIT-3/GIT-4 for now).
- The benchmark second pass was not done independently by a human (see above).
- Generalization repo deferred (cut line #4).

**Next (M1, walking skeleton):** monorepo with a Spring Boot backend and an Angular shell; `deploy/compose.yaml` (pgvector, backend, frontend, Caddy); Flyway V1 baseline; health, ProblemDetail, correlation-ID and JSON logs; quality gates; GitHub Actions CI; login with a seeded user plus `POST/GET /api/projects` with ownership enforced. Lessons to carry forward: watch the space in the repo path for Docker bind mounts, and plan context-budget work early, since prompt processing dominates local chat time.

### Later (ideas parked per GEN-3)
- Index `openapi.yml` (and other spec files) so API-first projects' endpoints are discoverable.
- Benchmark candidate: "Is repository call timing actually active?" (CallMonitoringAspect not registered).

## 2026-11-08 — M1 (session 1): steps 1–3
- Did:
  - Step 1: backend generated from start.spring.io: Spring Boot 4.1.2 (current GA), Java 25, Maven wrapper 3.10.0 (script-only, no wrapper jar). Main class `DevMindApplication`. Added springdoc 3.2.0, pgvector 0.1.6, JSpecify 1.0.1, ArchUnit 1.5.1, Awaitility.
  - Step 2: modules `shared` (OPEN), `identity`, `project`, `job`; every package has an `@NullMarked` `package-info.java`.
  - Step 3: quality gates bound to `verify`: Enforcer (no Lombok/H2, Java ≥ 25, dependency convergence), Error Prone 2.52.0 + NullAway 0.14.3 (`OnlyNullMarked`, NullAway at ERROR) with `-Xlint:all,-processing` and `failOnWarning`, Spotless 3.11.0 + palantir-java-format 2.103.0 (+ sortPom), Checkstyle 14.4.0 (no `System.out`/`printStackTrace`, no star imports, GEN-4 type-name ban, GEN-5 TODO format, GEN-7 length warnings), JaCoCo 0.8.16 (80% line floor on indexing/retrieval/qa/impact internals). `ModularityTest` + `ArchitectureTest` (13 rules: ARCH-3/5/8, API-1, ADR-0005, JAVA-6/9/11, SEC-4, SPRING-1/2).
- Decision: **formatter = palantir-java-format** (ADR-0013 updated).
- Deviation: Initializr's Modulith JPA event registry, observability, actuator and runtime artifacts were dropped. The JPA registry needs an `event_publication` table, which `ddl-auto=validate` rejects; add it back with a Flyway migration in the milestone that first publishes events (ARCH-6).
- Verified (deliberate violations, then removed): NullAway (null return), Error Prone `ReferenceEquality` (fails via `failOnWarning`), ArchUnit (field `@Autowired`, `Instant.now()`), Checkstyle (`*Helper`, bare TODO, `System.out`), Enforcer (Lombok), Spotless (unformatted file).
- Measured: `./mvnw clean verify` 34 s warm (16 tests; context test on `pgvector/pgvector:pg17` ~14 s).
- Broke / surprised:
  - This terminal's PATH lacks `java`; Maven runs via `JAVA_HOME`. The user's shell is fine.
  - Spotless's sortPom option is `nrOfIndentSpace`, not `nrIndentSpace`.
  - ArchUnit `owner(...)` needs `JavaClass.Predicates` (`assignableTo`/`equivalentTo`), not `HasType.rawType`.
  - `archRule.failOnEmptyShould=false` is set, because many rules target layers that don't exist yet.
- Next: step 12 (CI), then step 4 (Testcontainers base + V1 migration).
- Step 12 (same session): `.github/workflows/ci.yml` with `backend` (`./mvnw -B -ntp verify`) and `secrets` (pinned `ghcr.io/gitleaks/gitleaks:v8.30.1` image, full history) jobs; `.github/dependabot.yml` for maven + github-actions. Actions pinned to current majors (checkout v7, setup-java v6). gitleaks-action v3 was dropped after its binary download (old 8.24.3 from the renamed `zricethezav` repo) returned 504 on two runs. The frontend job and npm Dependabot entry come with step 9. Local pre-checks: gitleaks 8.30.1 over all 7 commits found no leaks; actionlint clean.

### Later (ideas parked per GEN-3)
- ~~Load Mockito as a `-javaagent` in Surefire~~ Done 2026-11-08 (modernization pass, below).

## 2026-11-08 — M1 (session 1, cont.): step 4
- Did: `support/TestcontainersConfiguration` (pinned image, reuse when enabled locally), `@IntegrationTest` (SpringBootTest + Testcontainers + `test` profile), `V1__baseline.sql` (`app_user`, `project`, `job`; extensions vector, pg_trgm, citext), `SchemaTest` (DB-2: every FK has a supporting index, via `pg_catalog`), `PersistenceSettingsTest` (SPRING-3). Minimal `application.yaml` (open-in-view off, ddl-auto validate); step 5 extends it. The Initializr sample test is removed.
- Decisions / deviations from the step text:
  - Image pinned to **`pgvector/pgvector:0.8.7-pg17`** instead of the floating `pg17` tag (TEST-4). Step 11's compose file must use the same tag.
  - **Added `job_project_idx`.** In the plan's DDL, `job.project_id` was covered only by the *partial* `job_idempotency_uk` index, which excludes FAILED rows and so can't serve cascade deletes. The schema test treats partial indexes as non-supporting. Verified: dropping the index fails the test with `job.job_project_id_fkey`.
  - Extra DB-3 constraints: `email` ≤ 254 chars, `attempts >= 0`, `max_attempts >= 1`.
- Measured: `./mvnw verify` 36 s, 19 tests. Testcontainers reuse isn't enabled on this machine yet, so each run starts a fresh container (~13–18 s).
- Next: step 5 (errors, correlation ID, logging, clock, profiles).

## 2026-11-08 — M1 (session 1, cont.): step 5
- Did: `Clock` bean (`shared.internal`); `CorrelationIdFilter` (highest precedence, validated `X-Correlation-Id` or a generated UUID, MDC + response header, MDC cleared in `finally`); `ProblemDetailsAdvice` extending `ResponseEntityExceptionHandler`, so Spring MVC's own errors get the same shape. Every problem has `type = https://devmind.dev/problems/<code>`, `code` and `correlationId`; validation adds `errors[]`; unexpected errors are logged at ERROR and answered with a generic 500. Shared public API: `DomainException` → `NotFoundException` (404), `ConflictException` (409). `application.yaml` baseline plus `local` / `test` / `prod` profiles (ECS JSON logs in local/prod, actuator on 8081 in prod, no secrets). `@ConfigurationPropertiesScan` on the app.
- Tests (30 total, 44 s): correlation filter unit tests (echo, generate, reject a log-forging value, MDC cleared on failure); ProblemDetail mappings (unknown endpoint 404, not-found, conflict, validation 400, 500 without internals); actuator exposes only health/info/metrics.
- Decisions:
  - Web infrastructure lives in `shared.internal(.web)`; the `shared` top level stays value types plus the exception bases. Exceptions are classes, not records; ARCH-3's list doesn't name them, so noted here.
  - The catch-all handler rethrows `AccessDeniedException`/`AuthenticationException`, so Spring Security still answers 401/403 (matters from step 6).
  - Test-only controllers are nested in the test class: `TestTypeExcludeFilter` keeps them out of component scanning, so they won't show up in the step 7 authorization matrix.
- Deferred: the "invalid config fails startup" binding test comes with the first `@ConfigurationProperties` record (step 6 seed config). M1 has no tunables yet, and adding one just for the test would be dead code (GEN-5).

## 2026-11-08 — M1 (session 1, cont.): modernization pass before step 6
- Web tests moved from classic MockMvc + Hamcrest `jsonPath` to **`MockMvcTester`** (AssertJ, Spring 6.2+/7), matching TEST-7. ProblemDetail bodies are checked with `bodyJson().isLenientlyEqualTo(...)`. Actuator checks are now `@ParameterizedTest`s.
- **NullAway JSpecify mode** on (`-XepOpt:NullAway:JSpecifyMode=true`), the mode Spring 7 is checked with; it also covers nullness inside generics. The existing code compiled clean.
- **Mockito loaded as `-javaagent`** (`dependency:properties` + `@{argLine}` after JaCoCo) instead of self-attaching, which the JDK is phasing out (JEP 451). `-Xshare:off` on the test JVM only silences the CDS notice the agent causes.
- Result: 37 tests, `./mvnw verify` 32 s, no JVM/Mockito warnings left.
- **Modernizer Maven Plugin 3.5.0** added as a `verify` gate (JAVA-15, MUST; standards v1.2): legacy APIs the Java 25 target has replaced fail the build, in main and test bytecode. Probe: `Collections.emptyList()` → "Prefer java.util.List.of()", build failed. `Vector` and charset-name probes were already caught earlier by Error Prone (`JdkObsolete`, `StringCharset`); the two gates overlap.
- Still unverified: springdoc 3.2.0 on Boot 4.1 (step 8).

## 2026-11-10 — M1 (session 2): step 6
- Did: identity public API `UserId` (record) and `CurrentUser` (interface, backed by the security context; throws an AuthenticationException → 401 when nobody is signed in). `AppUser` entity + repository (email lookups `CAST(:email AS citext)`: a varchar parameter would make Postgres compare as text, case-sensitively). `UserRegistrationService` (delegating encoder → `{bcrypt}`), `AppUserDetailsService`, `AuthenticatedUser` principal (serializable plain values, hash erased after login). `SecurityConfiguration`: `csrf.spa()` with our own `CookieCsrfTokenRepository` (SameSite=Lax), session fixation `changeSessionId`, form login/basic/request cache off, entry point and access-denied handler delegate to the MVC exception resolver so 401/403 are the usual ProblemDetails. `AuthController`: `POST /api/auth/login`, `GET /api/auth/me`, `GET /api/auth/csrf` (204, issues the cookie). `UserIdMdcFilter` adds `userId` to the MDC (OBS-1). `local` seed user via validated `DemoUserProperties` (`DEVMIND_SEED_PASSWORD`, 12–72 chars, fail fast). Session cookie `HttpOnly; Secure; SameSite=Lax`, cookie-only tracking; `local` turns off `Secure` for plain-http localhost.
- New problem codes: `invalid-credentials` (401, same for unknown email and wrong password), `unauthenticated` (401), `invalid-csrf-token` (403), `access-denied` (403).
- Decisions / deviations from the step text:
  - **Logout is Spring Security's `logout()` filter** on `POST /api/auth/logout` (204, invalidates the session, clears the context and the CSRF token), not a controller method (GEN-9). So it won't appear in the step 7 handler matrix or the step 8 OpenAPI spec; the frontend calls it directly.
  - **`ProblemDetailsAdvice` now handles `AuthenticationException`/`AccessDeniedException`** instead of rethrowing them (step 5 behaviour). No method security is used; if it ever is, an anonymous AccessDenied must become 401.
  - **Non-health actuator endpoints need a login** rather than `denyAll`: SPRING-5's exposure test needs to tell 200 from 404, and in `prod` actuator is only on internal port 8081 anyway.
  - The controller login applies the session strategy itself (new session ID + CSRF token rotation) and reads the rotated token, so the login response already carries a new XSRF-TOKEN cookie.
  - `CurrentUser` is a singleton reading the thread-bound security context, not a request-scoped proxy.
  - The registration existence check isn't race-proof; the unique index is the backstop (no public sign-up in v1).
  - The config-binding test deferred from step 5 is `DemoUserPropertiesTest` (`ApplicationContextRunner`).
- Broke / surprised:
  - MockMvc's `csrf()` post-processor permanently swaps the CsrfFilter's repository for a session-backed test one in the shared context, so cookie assertions under MockMvc see no XSRF-TOKEN. And a `MockHttpSession` has no requested session ID, so the fixation strategy doesn't rotate it. Both are tested in `SessionCookieTest` instead: `RANDOM_PORT` + JDK `HttpClient` over loopback, the same flow as curl (csrf → login with cookie + header → me), plus cookie flags, token rotation and session ID rotation.
  - Bash heredocs containing apostrophes fail in this agent shell; use the editor tools for Java sources.
- Measured: 55 tests, `./mvnw verify` green.
- Not verified by hand: curl against a running `local` app. That needs the compose database (step 11); `SessionCookieTest` automates the same flow.
- Next: step 7 (project module, `ProjectAccessPolicy`, authorization matrix). It needs a way to resolve `UserId` → `app_user.id` for `project.owner_id`, which is a public identity API decision.

## 2026-11-10 — M1 (session 2, cont.): step 7
- **Decision (owner's call): `project.owner_id` is a uuid FK on `app_user(public_id)`** (`V2__project_owner_public_id.sql`), not a bigint FK on `app_user(id)`. The project module only knows the public `UserId`, so ownership checks are one indexed query with no call into identity, and no internal ID crosses a module API. This is the one FK that departs from the "bigint FKs internally" convention; architecture §4's table is updated. Rejected: an identity lookup API (internal IDs across modules, an extra query per request) and an internal ID in `CurrentUser`.
- Did: public API `ProjectId`, `SourceType`, `ProjectSummary`, `ProjectAccessPolicy` (`long requireOwner(UserId, ProjectId)`, 404 `project-not-found` for missing and foreign alike), `ProjectApi`. `Project` entity + repository (every query filters by owner). `OwnerProjectAccessPolicy`; `ProjectService` (create, listOwn, get, delete; get/delete call the policy first, SEC-1). `ProjectController`: `POST /api/projects` → 201 + relative `Location`, `GET /api/projects?page&size&sort`, `GET/DELETE /api/projects/{projectId}`. New codes: `project-not-found` (404), `project-name-taken` (409).
- Paging (API-6): explicit `page ≥ 0`, `1 ≤ size ≤ 100`, `sort` matching `^(name|createdAt)(,(asc|desc))?$` via Bean Validation, so anything else is a 400 `validation-failed`, not a silent clamp. The `ProjectSort` whitelist maps to entity properties, with `id` as a tie-breaker for stable pages. Responses are Spring Data's `PagedModel` (`content` + `page`), the stable JSON shape for pages (GEN-9), instead of a hand-written page DTO.
- Duplicate names: an existence check, plus `saveAndFlush` catching `DataIntegrityViolationException` for the race. Known gap: an FK violation (owner deleted mid-request) would also map to 409; it's harmless in v1.
- `AuthorizationMatrixTest` (TEST-9): enumerates `requestMappingHandlerMapping`, and each `method + pattern` must be in `MATRIX` as `Public`, `Authenticated` or `OwnerScoped(pathVariable)` (sealed). Dynamic tests: public endpoints admit anonymous callers; every other endpoint gives anonymous callers 401 `unauthenticated`; owner-scoped endpoints give a stranger 404 first, then the owner 2xx. Infrastructure rows: `* /error` and springdoc's four endpoints, all `Authenticated` until step 8 decides. Verified: adding an unclassified `GET /api/projects/{projectId}/probe-unclassified` fails the test and names the endpoint; the probe was removed afterwards.
- `support/TestUsers` registers a unique user and signs in through the real login endpoint (a genuine session, not a mock principal).
- Measured: 88 tests, `./mvnw verify` green. The matrix test's own cases take about 6 s; the first integration class pays container and context startup.
- Next: step 8 (OpenAPI contract). Decide whether `/v3/api-docs` and swagger-ui are public, and update the matrix rows.
- Idiom audit of steps 6–7 (owner request). Modernizer (JAVA-15) passed on main and test bytecode; it only sees legacy JDK and library APIs, so framework idioms were checked by hand against GEN-9. Fixed: `SessionCookieTest` moved from the JDK `HttpClient` with hand-parsed `Set-Cookie` headers to Spring Framework 7's **`RestTestClient`** (`@AutoConfigureRestTestClient`, new test dependency `spring-boot-resttestclient`), with built-in `expectCookie().httpOnly/secure/sameSite` assertions; it also gained an explicit check on the XSRF cookie's flags. Smaller: `Comparator.comparing` in the matrix test, and the `ProjectSort` lookup over `values()` (`Sort.Direction.fromString` is already case-insensitive). Kept on purpose: the `sessionFixation(f -> f.changeSessionId())` lambda; the method reference goes through a generic inner class and trips `-Werror` raw-type lint. 89 tests, `verify` green.

## 2026-11-11 — M1 (session 3): step 8
- **Decision (owner's call): the API docs need a session.** `/v3/api-docs` and swagger-ui stay `Authenticated` in the matrix; swagger-ui works after logging in, because the browser sends the session cookie.
- Did: springdoc spec at `/v3/api-docs`, OpenAPI 3.1, `/api/**` only, `application/json` by default, keys sorted so the file diffs cleanly. `OpenApiContractTest` signs in, fetches the spec through `MockMvcTester`, pretty-prints it with Boot's Jackson 3 `JsonMapper` (LF, final newline) and compares it with the committed `backend/openapi.json`. `-DupdateOpenApi=true` rewrites the file. Verified: raising a DTO's `@Size(max)` without regenerating fails the build with the regenerate command in the message; reverted.
- Making the spec complete enough to generate frontend types from:
  - **Errors by rule** (`shared.internal.web.OpenApiConfiguration`, runs last): every operation gets 500. Any operation with a body or parameters gets 400, a path variable adds 404, and every 4xx/5xx response's body is `application/problem+json` with a `Problem` schema. `Problem` is a doc-only record mirroring what `ProblemDetailsAdvice` emits. `override-with-generic-response` is off, since springdoc can't read statuses from our `ResponseEntity<Object>` handlers. Operation-specific errors go on the handler: 409 `project-name-taken`, and the login's 401 `invalid-credentials`.
  - **Security by rule** (`identity.internal.web.SecurityApiDocumentation`, runs first): `session` (JSESSIONID cookie) and `csrf` (`X-XSRF-TOKEN` header) schemes. The public operations are read from `SecurityConfiguration.PUBLIC_ENDPOINTS`, now the single list the filter chain's `permitAll` uses too. Everything else gets `session` + 401, and unsafe methods add `csrf` + 403.
  - **Logout is in the spec after all**, unlike what step 6 expected: the customizer adds `POST /api/auth/logout` (204), since springdoc can't see the filter.
  - **Nullability:** springdoc's `java-nullable-property-customizer` (off by default) turns JSpecify `@Nullable` into `type: [x, "null"]`. Since the code is `@NullMarked`, every other property is made `required`, so generated TS types aren't all optional (`defaultBranch`, `correlationId`, `errors` and `instance` stay optional).
  - Real statuses instead of springdoc's guessed 200s: `@ResponseStatus(NO_CONTENT)` on delete and csrf, which now return `void`, and `@ApiResponse` 201 with a `Location` header on create. The `CsrfToken` argument is `@Parameter(hidden = true)`.
  - **Operation IDs are the method names**, so they're now explicit and unique (`createProject`, `listProjects`, `getProject`, `deleteProject`, `logIn`, `getCurrentUser`, `issueCsrfToken`, `logOut`). springdoc would silently suffix a duplicate such as `list` with `_1`.
- Broke: a lambda over swagger-models' raw `Map<String, Schema>` entries tripped `-Werror` rawtypes. I iterate the key set instead.
- Measured: 90 tests, `./mvnw verify` green (Modernizer included).
- Next: step 9 (frontend scaffold); its `api:types` script consumes `backend/openapi.json`.

## 2026-11-11 — M1 (session 3, cont.): step 9
- Did: `frontend/` from Angular CLI **22.2.6** (Node 26 LTS via `.nvmrc`, TypeScript 6.0, Vitest 5, standalone, no `zone.js`). angular-eslint 22.6, Prettier (`printWidth: 120`), PrimeNG 22.1 + `@angular/cdk` + Aura theme via `providePrimeNG`, primeicons. Dev proxy `/api` → `:8080` wired into `ng serve`. `api:types` generates `src/app/core/api/schema.d.ts` from `backend/openapi.json` (and runs Prettier on it, so the output is stable). Required fields come out non-optional, nullable ones as `?: T | null`, thanks to step 8's nullability rule.
- Angular 22 defaults that change the step text: **zoneless and OnPush are the defaults**, so `app.config.ts` needs no `provideZonelessChangeDetection()` and components no `changeDetection`. `prefer-on-push-component-change-detection` now flags opting *out* (`Eager`/`Default`), so it stays on as the FE-2 gate. `tsconfig` spells out `strict` and `strictTemplates` anyway (FE-1), plus `noUncheckedIndexedAccess` and `exactOptionalPropertyTypes`.
- ESLint (`eslint.config.mjs`, ESM): typescript-eslint **`strictTypeChecked` + `stylisticTypeChecked`** with `projectService`, angular-eslint TS + template recommended + template accessibility, plus `prefer-inject`, `prefer-signals`, `prefer-output-emitter-ref`, `no-uncalled-signals`, `no-implicit-take-until-destroyed`, template `prefer-control-flow`/`no-any`/`button-has-type`. SEC-9: `no-restricted-syntax` bans `bypassSecurityTrust*` in TS and `[innerHTML]`/`[outerHTML]` bindings in templates. FE-5: `eslint-plugin-boundaries` 7 with elements `app`, `bootstrap`, `core`, `shared`, `feature` (captured name); a feature may import core, shared and its own files only, shared only shared, core only core/shared. `no-extraneous-class` allows decorated empty classes.
- Verified with throwaway probes (deleted): a feature importing another feature, shared importing core, `ChangeDetectionStrategy.Eager`, `bypassSecurityTrustHtml`, `[innerHTML]` and `any` each produced exactly one error; feature → core and feature → own file passed.
- Broke / surprised:
  - `openapi-typescript` 7.13 (latest, also `next`) declares `peer typescript ^5.x`; Angular 22 uses TS 6. Solved with a package-scoped npm `overrides` entry (`"openapi-typescript": { "typescript": "$typescript" }`) rather than a global `--legacy-peer-deps`; output verified. Remove the override once it supports TS 6.
  - npm 11 no longer runs dependency install scripts unless approved (esbuild, lmdb, @parcel/watcher, msgpackr-extract). Build, tests and `ng serve` don't need them (prebuilt optional binaries), so none are approved.
  - eslint-plugin-boundaries 7 element patterns match folders, not files: `src/app` and `src` work because a file belongs to its deepest matching element.
- CI: new `frontend` job: `npm ci`, regenerate API types and `git diff --exit-code` (stale types fail), `format:check`, `lint`, `test`, `build`. Dependabot: npm `/frontend`, weekly, with Angular and PrimeNG packages grouped so they upgrade together.
- Folders: only `core/api` exists so far; git doesn't track empty folders, so `core/auth`, `core/http`, `shared/` and `features/projects` arrive with their code in step 10.
- Measured: lint, 1 test, build (initial 398 kB raw / 90 kB transfer) and format check all green after a clean `npm ci`.
- Next: step 10 (login page, auth store, projects feature).

## 2026-11-14 — M1 (session 4): step 10
- Did: `core/http`: `correlationIdInterceptor` (a `crypto.randomUUID()` per request in `X-Correlation-Id`), `errorInterceptor`, `ErrorNotifier` (PrimeNG `MessageService`, `<p-toast>` in the shell), `problem.ts` (narrows an `HttpErrorResponse` to the generated `Problem`, builds the toast text with the correlation ID). `provideHttpClient(withInterceptors(...), withXsrfConfiguration({ cookieName: 'XSRF-TOKEN', headerName: 'X-XSRF-TOKEN' }))`. `core/auth`: `AuthApi`, `AuthStore` (`user`, `isAuthenticated`, `initialize`/`loadCurrentUser`/`logIn`/`logOut`), functional `authGuard`. `provideAppInitializer` runs csrf → me before the first route. `features/login` (login page) and `features/projects` (lazy `projects.routes.ts` that provides `ProjectsApi` + `ProjectsStore` at route level; `projects-page` container; presentational `project-list` and `create-project-dialog`, FE-6). Shell header shows the user's name and a sign-out button.
- Deviations from the step text:
  - **File names follow FE-14** (`projects-page.ts`, `auth-store.ts`, `projects-api.ts`), not the step's `*.component.ts` / `projects.store.ts`.
  - **Signal forms instead of reactive forms** for login and create-project: `form()`, `[formRoot]`, `[formField]`, `submission.action` are `@publicApi 22.0` (stable), and keep form state in signals like the rest of the app (FE-3, GEN-9 latest idioms).
  - **The interceptor doesn't handle every 401.** An `HttpContextToken` (`LOCALLY_HANDLED_STATUSES`) lets `AuthApi` mark 401 as an expected answer on `GET /api/auth/me` (signed out) and `POST /api/auth/login` (wrong credentials), so app start doesn't bounce to `/login` and a typo doesn't toast. Any other 401 forgets the user (`AuthStore.forgetUser`) and navigates to `/login`.
  - Logout clears the XSRF cookie server-side, so `AuthStore.logOut` fetches a fresh token right away; otherwise the next login gets 403.
  - Login messages: "Email or password is incorrect." for 401, "Could not sign in. Try again." otherwise; neither says whether the email exists.
  - Projects list loads the first page only (`size=100`, the server max, `createdAt,desc`) and says how many older projects are hidden; paging comes when someone has 100+ projects. Delete has no UI yet (the step doesn't ask for it).
- PrimeNG 22: `pButton` no longer has `label`/`loading` inputs, so buttons are `<button pButton type=…>` with text content and `[disabled]`. The source-type picker is a native `<select>` (styled `p-inputtext`) bound with `[formField]`.
- Lint caught: `get<void>` (`no-invalid-void-type`, now `get<null>` for 204s) and comparing `error.status` with the `HttpStatusCode` enum (`no-unsafe-enum-comparison`); one `isUnauthorized()` helper in `problem.ts` compares with `401`.
- Tests (Vitest, `HttpTestingController`): `AuthStore` through the real error interceptor (login ok / 401 / 500, initialize restores session / 401 / server down, logout refreshes csrf), `errorInterceptor` (unexpected 401 → forget + `/login`, expected 401 untouched, Problem → toast with correlation ID, non-Problem fallback), `correlationIdInterceptor`, `authGuard`, `ProjectsStore` (load, hidden count, load error, create prepends, create 409). 20 tests.
- Verified end to end: throwaway `pgvector/pgvector:0.8.7-pg17` container, backend on `local`, `ng serve`, then the browser's request sequence with curl through the dev proxy (cookies + `X-XSRF-TOKEN`): csrf 204 → me 401 → bad password 401 `invalid-credentials` → login 200 → create 201 → duplicate 409 `project-name-taken` → list 200 with the project → `/projects` deep link served → logout 204 → me 401. Container removed afterwards. Not done: clicking through the UI in a real browser.
- Measured: format, lint, 20 tests, production build green. **Initial bundle 637 kB raw / 140 kB transfer** (step 9: 398 kB), over Angular's default 500 kB *warning* budget (error at 1 MB); about 370 kB of it is PrimeNG + the Aura theme. Open question for the owner: raise the warning budget or trim PrimeNG from the shell.
- Next: step 11 (Docker Compose stack).

## 2026-11-14 — M1 (session 4, cont.): step 11
- Did: `backend/Dockerfile` (multi-stage: `eclipse-temurin:25.0.5_8-jdk-noble` runs `./mvnw -DskipTests package` with a BuildKit cache for `~/.m2`, then `java -Djarmode=tools … extract --layers`; runtime `eclipse-temurin:25.0.5_8-jre-noble`, UID 10001, layers copied least- to most-changed, `java -XX:MaxRAMPercentage=75 -jar app.jar`). `frontend/Dockerfile` (`node:26.13.1-alpine` → `npm ci && npm run build`; runtime `caddy:2.11.9-alpine` with `/srv` + Caddyfile). `deploy/Caddyfile` (zstd/gzip, `/api/*` → `backend:8080`, SPA fallback, nosniff / no-referrer / DENY, `Server` header dropped). `deploy/compose.yaml`, `deploy/.env.example`, `.dockerignore` for both images. Dependabot now covers the Dockerfiles (`docker`) and `deploy/` (`docker-compose`).
- Choices:
  - **Dockerfile, not Buildpacks**: explicit, readable, and non-root is one line. Image tags are pinned to exact versions found by pulling the floating tags and reading `JAVA_VERSION`/`NODE_VERSION`/`CADDY_VERSION`.
  - **The Caddyfile stays in `deploy/`** and reaches the web image through a Compose `additional_contexts: { deploy: . }` named context (`COPY --from=deploy`), so the frontend build context stays `frontend/`. Standalone: `docker build --build-context deploy=deploy frontend`.
  - **`demo` is an add-on profile owning the seed config** (`application-demo.yaml`); `DemoUserSeeder`/`DemoUserProperties` are `@Profile("demo")`. `local` includes it through `spring.profiles.group.local: demo` instead of a second copy of the seed block. Compose runs `prod,demo`.
  - **Required env vars fail fast in Compose** (`${DB_PASSWORD:?…}`, `${DEVMIND_SEED_PASSWORD:?…}`), not only at Spring startup.
  - **Backend healthcheck** without curl/wget (the JRE image has neither): bash `/dev/tcp` to the internal actuator port 8081. `web` waits for `backend` healthy, `backend` for `db` healthy, so `up --wait` means usable.
  - **Left out `DEVMIND_AI_OLLAMA_BASE_URL`** from the step text: nothing reads it until the AI module exists (M3); add it then.
- Verified (separate project `-p devmind-verify`, throwaway env file, torn down with `down -v --rmi local`): build 71 s cold; `up --wait` all healthy; at `http://localhost:8088`: index 200, `/projects` deep link 200, security headers present, zstd encoding; csrf 204 → login 200 → me 200 → create 201 → list shows it. Ports 8080/8081 not reachable from the host; `/actuator` and `/v3/api-docs` through Caddy get the SPA, not the backend. Container runs as `uid=10001`. Backend restart: the seeder is idempotent (one "Seeded" line across two starts). `local` against the compose DB logs profiles `local`, `demo`. `./mvnw clean verify` green (90 tests); gitleaks clean.
- Noted:
  - The session cookie is `Secure` under `prod`, served over plain http at `localhost:8088`. Chrome and Firefox treat `localhost` as a secure context and accept it; Safari may not. HTTPS (Caddy's internal CA or a real host) is a deployment question for later, not M1.
  - Image build repeats the known npm install-script warnings (step 9) and the 500 kB budget warning (step 10).
- Next: step 13 (close out M1). The CLAUDE.md "Commands" section is still a placeholder; fill it there.

## 2026-11-15 — M1 closed
- **Exit met** (PLAN.md M1): the owner ran a fresh `docker compose up` in their own browser at `localhost:8088`: login, create a project, F5 keeps the session (the `Secure` cookie is accepted on localhost), duplicate name shows the 409 toast, sign out. CI on `main` is green for the last commit with every gate enforcing (backend `verify`, frontend types/format/lint/tests/build, gitleaks full history). Exit checklist in the M1 tracker all ticked, with the evidence in earlier entries: deliberate-violation probes (steps 3, 9), `AuthorizationMatrixTest` failing on an unclassified endpoint (step 7), committed `openapi.json` + types checked in CI (steps 8, 9).
- Wrap-up: CLAUDE.md "Commands" filled in (backend gates, OpenAPI + types regeneration, dev run, compose) and the current milestone set to M2. README gained the status and a "Run it" section.
- What fought back in M1:
  - **Error Prone + NullAway on JDK 25** worked without the planned JDK 21 toolchain fallback, but only with the `--add-exports`/`--add-opens` lines for `jdk.compiler` in `backend/.mvn/jvm.config`; NullAway in JSpecify mode came free once `@NullMarked` was everywhere.
  - **CSRF with a SPA:** `csrf.spa()` plus our own `CookieCsrfTokenRepository` (SameSite), the JSON login rotating the token itself, MockMvc's `csrf()` silently replacing the repository (cookie tests had to move to a real server), logout clearing the cookie so the SPA must fetch a new token, and the SPA's expected 401s (`/me`, `/login`) needing to bypass the global 401 redirect.
  - **Zoneless/OnPush as Angular 22 defaults** made several step instructions obsolete (no providers to add); the lint rule became "never opt out". Signal forms being stable in 22 replaced reactive forms.
  - Tooling on this machine: Java, Node and the Docker CLI are not on the agent's PATH (see the commands in each session); a space in the repo path didn't break Docker build contexts.
- Time: not tracked per step; spread over sessions on 2026-11-08, -10, -11, -14 and -15.
- Carried into M2 (not blockers):
  - Initial bundle 637 kB over the 500 kB warning budget (step 10); deferred, the owner still decides between raising the budget and trimming PrimeNG.
  - Open Dependabot PRs to triage: TypeScript 7 (check Angular 22 supports it before merging), `eclipse-temurin` 26 (a non-LTS Java; the project targets 25 LTS, so likely ignore and add a Dependabot `ignore` for non-LTS majors), jsdom 31 (major), plus routine Angular/PrimeNG/typescript-eslint bumps.
  - HTTPS for compose (only needed beyond localhost); `DEVMIND_AI_OLLAMA_BASE_URL` arrives with the AI module.
- Next: tag `m1`, then M2 (ingestion and structural index), starting from docs/milestones/M2-ingestion-and-indexing.md.

## 2026-11-15 — M2 (session 1): step 1
- Did: `V3__indexing_core.sql` with `repository_revision`, `file_blob`, `revision_file`, `code_symbol`, `code_chunk`, following the step-1 SQL. `SchemaTest` now also checks the new tables, that deleting a project cascades through revision → files → blob → symbols → chunks (architecture §4.2), the revision idempotency key, lowercase-hex SHA, symbol line ranges and the symbol-kind CHECK. The generic FK-index check covers the new FKs with no changes needed.
- Choices / deviations:
  - **`V3`, not `V2`**: `V2__project_owner_public_id.sql` was taken in M1 step 7. Fixed the file name in the M2 plan.
  - **Added CHECKs the step SQL didn't have** (DB-3): `index_config_hash` and `content_hash` must be 64 lowercase hex characters; `redaction_count`, `token_estimate` ≥ 0; `revision_file.path` at least 1 character.
  - **`redaction_count` on `file_blob`, `chunker_version` on `code_chunk`** (as in the step SQL). Architecture §4.1 had `redaction_count` on `code_chunk` instead; updated it. Redaction has to happen before the blob content is stored, so the blob is where the count belongs.
- Verified: `./mvnw clean verify` green (93 tests).
- Next: step 2 (job worker).

## 2026-11-15 — M2 (session 1, cont.): step 2
- Did: the `job` module. Public API `JobApi` (submit, get), the `JobHandler` SPI with `JobContext` (payload, progress, heartbeat) and a sealed `JobOutcome`, plus `JobId`, `JobType`, `JobStatus`, `JobRef`, `JobView`, `JobProgress`. Internals: `JobQueries` (JdbcClient: insert-if-absent, `SKIP LOCKED` claim, lease-guarded writes), `JobRunner` (claim, run, record outcome), `RunningJob` (the context), `JobWorker` (`SmartLifecycle` poller on virtual threads, `Semaphore` for `max-concurrent`), `RetryBackoff` (exponential with equal jitter), `JobProperties` (`devmind.job.*`), and `GET /api/jobs/{jobId}`. A `devmind.jobs{type,status}` counter (OBS-4) and `jobId` in the MDC while a handler runs (OBS-1).
- Choices / deviations from the step text:
  - **`ProjectAccessPolicy.requireOwner(UserId, long)`** added (owner's decision): a job row only has the internal `project_id`, and ADR-0010 wants job lookups to go through the policy. One indexed `exists` query. The `job` module now depends on `project` and `identity` (no cycle); architecture §3.2 updated.
  - **A stranger gets `job-not-found`, not `project-not-found`.** Otherwise the code would reveal that the job exists (API-8). `JobService` translates the policy's 404.
  - **`JobOutcome handle(JobContext)` instead of `void handle`.** A sealed `Succeeded | RetryableFailure | PermanentFailure` makes "never retry validation errors" (ERR-3) the handler's explicit choice (JAVA-7, ERR-2). A thrown exception counts as retryable `unexpected-error`, and only the exception's class name is stored (ERR-5).
  - **Lease fencing by attempt number.** Every write while running is guarded by `locked_by` *and* `attempts`, so a worker whose lease expired can't overwrite the attempt that took over, even when the same worker reclaimed its own job.
  - **Expired lease on the last attempt → `FAILED` (`lease-expired`).** The claim only reclaims expired jobs with attempts left; a sweep each poll fails the rest. Without it, a job whose worker died on attempt 3 would sit in RUNNING forever, or be run a fourth time.
  - **The worker only claims types that have a handler.** No handler exists yet in production, so nothing is claimed until indexing registers one in step 7.
  - **Left out `isCancelled()`.** Nothing cancels jobs yet (no endpoint in M2); add it with the first cancel use case. `CANCELLED` stays in the enum because the CHECK constraint has it.
  - **JdbcClient, not JPA, for `job`.** ADR-0005 lists jobs under JPA aggregates, but the claim and every lease-guarded write are native SQL, so one style for the module is simpler.
  - `max-attempts` comes from config (default 3) instead of the column default (GEN-6).
- Found while testing: **Jackson 3 turned `FAIL_ON_NULL_FOR_PRIMITIVES` on by default**, so the `progress` column's `{}` default couldn't bind to `JobProgress`'s `long`s. `JobQueries` reads the column through its own `StoredProgress` record with nullable fields instead of relying on mapper defaults.
- Tests: `JobRunnerTest` (success with payload and progress; retry with growing backoff, then FAILED at max attempts; permanent failure; exception message not stored; 4 workers draining 20 jobs with no duplicate claims; expired lease reclaimed and the stale attempt fenced; same-worker fencing; heartbeat; last-attempt lease expiry; progress throttle), `JobServiceTest` (idempotent submit, also with 8 concurrent submits; new job after FAILED; key validation; owner-only get), `JobWorkerTest` (start, drain, stop; never more than `max-concurrent` running), `JobControllerTest`, `RetryBackoffTest`, `JobOutcomeTest`, and a `JobOwnerScoped` row in the authz matrix. Time is a `MutableClock` bean; waits use Awaitility (TEST-5). The test profile sets `worker-enabled: false`.
- Verified: `./mvnw clean verify` green (135 tests); OpenAPI and frontend types regenerated; frontend `format:check` clean.
- Next: step 3 (ingestion: local and remote source snapshots).

## 2026-11-16 — M2 (session 2): step 3
- Did: the `ingestion` module. Public API `SourceSnapshotProvider.open(ProjectSource, ref)` returning a sealed `SnapshotOutcome` (`Opened(SourceSnapshot)` | `Failed(SourceProblem)`), plus `SourceSnapshot` (commit SHA, `SnapshotStats`, lazy `Stream<SourceFile>`), `SourceFile` and `SourceProblem` (stable code, retryable flag, fixed user-safe detail). Internals: `RefName` and `RemoteUrlPolicy` (pure rules), `SnapshotLimits`, `IngestionProperties` (`devmind.ingestion.*`), `SourceSnapshotService` (the boundary: every rejection becomes `Failed`, logged once), and the JGit adapter: `LocalRepositories` (SEC-2), `RemoteCloner` + `CloneGuard` + `CloneWorkspace` (SEC-3), `CommitSnapshots`/`GitSnapshot` (tree walk, lazy blobs), `JGitIsolation`. New dependency: JGit 7.8.1 (latest, GEN-9).
- Choices / deviations from the step text:
  - **A result type, not a `SourceRejected` exception.** ARCH-3 keeps exception classes out of public APIs, and a rejected source is an expected outcome (ERR-2). `SourceProblem.retryable()` lets step 7 map straight to `JobOutcome.retryable/permanent`, and `detail()` is fixed text, safe to store (ERR-5).
  - **`SourceSnapshot` is an interface, not a record.** It owns an open repository (and a clone directory), so a public record constructor would invite misuse. Blobs load only when the stream reaches them.
  - **The per-file size cap is applied in the snapshot**, from the object header, so an oversized blob is never loaded into memory (T3). Step 4 should take `stats().oversizedSkipped()` as `excluded.size` instead of checking again. As a result, an oversized file under `target/` counts as size, not path.
  - **Invalid paths are skipped and counted** (`invalidPathsSkipped`): longer than the `revision_file.path` limit (1000), or with empty, `.` or `..` segments, which only a crafted tree can contain. `SourceFile.isValidPath` is the single rule.
  - **Local confinement goes beyond `toRealPath()`.** Git can redirect reads through a `.git` gitfile, a worktree `commondir`, `objects/info/alternates`, or symlinks inside `.git`. The resolved Git and common dirs must be inside the root, contain no symlinks or junctions, and have no alternates. A lexical root check runs first, so a rejection never reveals whether a path outside the roots exists.
  - **JGit is cut off from the host's Git setup** (`JGitIsolation`, a `SystemReader` delegate): no system, user or JGit config, and no `GIT_*` env. Found while reading JGit: looking up the system config makes JGit run `git` on POSIX (SEC-4), and a user `url.<base>.insteadOf` would rewrite URLs past the host allow-list (SEC-3).
  - **Remote: `ls-remote` first, then fetch into a fresh bare repo.** A missing ref fails before any download. Branches and tags are fetched at depth 1. A SHA ref fetches every branch and tag with full history, bounded by the same limits, until M5 adds fetch-by-SHA. Bare instead of `setNoCheckout`, so there's no working tree at all. No submodules, no extra tags.
  - **No redirects at all** (`http.followRedirects=false`), stricter than "no cross-host redirects". A renamed GitHub repository must be entered with its new URL.
  - **Clone limits are enforced mid-transfer.** `CloneGuard` is the fetch's `ProgressMonitor`. JGit polls `isCancelled()`, which checks the wall-clock deadline and, every 500 ms, the clone's size on disk. Both are checked exactly again afterwards. It uses `System.nanoTime()` (elapsed time, not a stored instant, so JAVA-9 doesn't apply). JGit's own timeout bounds each read.
  - **Auto-gc is off in clones** (`gc.auto=0`). Found in the Linux run: after a fetch, JGit starts a background gc that races the clone's deletion and can leave files behind.
  - **Dropped JGit's fsck (`setCheckFetchedObjects`).** Its connectivity check fails on shallow clones ("peer did not supply a complete object graph"). Nothing is checked out, so the path rule in the tree walk covers what fsck would have protected.
  - **No test-only `file`-scheme flag in production config.** `RemoteCloner` trusts its caller and is tested directly against `file://` bare repos; `SourceSnapshotServiceTest` shows a `file://` URL can't get past the service.
  - **Refs are a conservative subset of Git names** (ASCII letters, digits, `._/-`, Git's segment rules). Resolution looks up exactly `refs/heads/x`, then `refs/tags/x`, then a SHA prefix (7-40 hex), so revision expressions (`main~1`, `HEAD@{1}`, `:/text`) are never evaluated.
  - **Clones go to a dedicated `devmind.ingestion.clone-directory`**, swept at startup, instead of the shared temp dir. One instance per directory.
  - Config: `allowed-roots` is empty by default (LOCAL rejected until configured); `local` lists `D:/dev/targets`; `test` uses `java.io.tmpdir`, where `@TempDir` fixtures live. Each root must exist at startup.
  - The `ingestion → job` arrow in architecture §3.2 isn't used yet.
- Tests: `RefNameTest`, `RemoteUrlPolicyTest` (29 rejected URL shapes, normalization, allow-list entry checks), `LocalSourceTest`:
  - `Contents`: branch, lightweight and annotated tags, full and short SHAs, branch over tag, committed vs dirty tree, bare repo, symlink and submodule entries, size, path and file-count limits, a crafted `..` tree, filters/fsmonitor/hooks never run (T14), close semantics.
  - `Confinement`: outside root, traversal, relative and NUL paths, no existence oracle, missing and non-repository paths, gitfile out vs in, alternates, root symlink, symlink in `.git`, no roots, bad roots at startup.

  Also `RemoteSourceTest` (shallow bare clone with redirects off, tag, SHA, clone deleted on close, missing ref and repository, size and time limits, nothing left behind), `CloneGuardTest`, `CloneWorkspaceTest`, `SourceSnapshotServiceTest`, `SourceSnapshotProviderIntegrationTest` (wiring and binding), `SourceFileTest`. `GitFixture` (test support) writes commits straight into the object DB, so SHAs are deterministic and symlink and submodule entries work on any OS. Step 7 reuses it.
- Verified: `./mvnw clean verify` green (273 tests; 2 skipped on Windows, the symlink escapes, because this account can't create symlinks). The Git adapter tests also ran in an `eclipse-temurin:25-jdk` Linux container, where the symlink tests run and pass. No API change, so OpenAPI and frontend types are unchanged.
- Next: step 4 (filters, normalization, secret redaction).

## 2026-11-16 — M2 (session 2, cont.): step 4
- Did: the ingestion pipeline. Public API `IngestionPipeline` (`rulesVersion()`, `process(SourceFile)` → sealed `FileOutcome` = `Kept(NormalizedFile)` | `Excluded(ExclusionReason)`), `NormalizedFile` (path, language, content, SHA-256, size, line count, redactions, encoding fallback), `ExclusionReason` (with stats keys such as `secretFile`), and `IngestionStats` (immutable fold: `of(SnapshotStats)` then `add(outcome)`, kept + excluded = total). Pure rules in `internal.domain`: `PathRules`, `BinarySniffer`, `TextNormalizer`, `SecretRedactor`, `ContentHash`. `SourcePipeline` (application) chains them in the table's order. Rules version `filters-1`, for the step 7 config hash.
- Plan changes (docs updated):
  - **Filter order:** architecture §5 and the step 4 table disagreed. I followed the table (secret-file patterns second, before anything reads content) and rewrote §5. The size cap ran in step 3, in the snapshot.
  - **The deny-list stops at Java/Kotlin source roots.** A `build`, `out` or `generated` directory below `src/*/java/` is a package, not build output (`com/acme/build/Builder.java`). The source-set name itself still counts, so `src/generated/java/...` is excluded.
  - **`credentials*` doesn't apply to code files** (Java, Kotlin, TypeScript), e.g. `credentials.service.ts`. Name patterns are case-sensitive, so `Credentials.java` is kept. Key-store extensions are case-insensitive.
  - **One more detector: unquoted values in properties and YAML** for keys ending in password/passwd/secret/token/api-key (`spring.datasource.password=...`). The plan's regex only caught quoted values, which would have left the most common Spring secret in place. Placeholders (`${...}`, `{cipher}`), URLs and values under 8 characters are skipped.
  - **The quoted-value rule also catches JSON keys** (`"apiKey": "..."`) and names that end in a secret word (`DB_PASSWORD`, `authToken`). It never catches names that only contain one (`passwordEncoder`, `tokenizer`). Only the value is replaced, so the code still reads sensibly.
  - **Also detected: Slack and Google API tokens and GitHub fine-grained tokens**, alongside AWS and classic GitHub tokens.
  - **No entropy check yet.** It's optional in the plan and flags hashes, IDs and test fixtures far more often than secrets in code. Recorded as a residual risk in T5.
- Details:
  - Private-key blocks keep their BEGIN and END lines; each body line becomes `«REDACTED»` and blank lines stay blank; one count per block. A key held on one line (JSON with `\n` escapes) is replaced between the markers. An unterminated block is redacted to the end of the file.
  - A token under a secret-like name is counted once, not twice.
  - Line count: a final line without a newline counts; an empty file has 0.
  - `NormalizedFile.toString()` leaves out the content (OBS-3).
- Tests: `PathRulesTest` (deny-list at any depth vs package and look-alike paths, secret files vs code, every extension → language), `TextNormalizerTest` (strict UTF-8, ISO-8859-1 fallback flagged, BOM, CRLF/CR, line counts), `BinarySnifferAndHashTest`, `SecretRedactorTest` (every detector positive and negative, key block structure, one-line and unterminated keys, placeholders, URLs, no double count, line count kept), `SourcePipelineTest` (each row, secret-file before extension, CRLF+BOM and LF hash the same, redaction before hashing, encoding fallback, and a real fixture commit whose stats add up to every tracked entry), `IngestionStatsTest`.
- Verified: `./mvnw clean verify` green (408 tests; 2 skipped on Windows, the symlink escapes from step 3). No API change, so OpenAPI and frontend types are unchanged.
- Next: step 5 (Java parser and symbol extraction, golden tests).

## 2026-11-16 — M2 (session 2, cont.): step 5
- Did: the `indexing` module's first code. Public SPI `CodeParser` (`supports`, `parse`, `version`) with `ParsedFile` (status, symbols, problems), `ParsedSymbol`, `SymbolKind` and `ParseStatus`. `JavaParserCodeParser` (`indexing.internal.parsing`, version `java-1`) collects types at any depth (class, interface, enum, record, annotation) and their methods, constructors (compact ones too) and fields (one per variable). New dependency: JavaParser 3.28.2 (latest, GEN-9) at language level `JAVA_26`, the highest it knows.
- Choices / deviations from the step text:
  - **Signatures are built from the AST, not with `getDeclarationAsString(true, false, true)`.** The golden review caught that it adds implicit modifiers (`abstract` on interface methods), drops `default` and method type parameters (`<U>`), pads with a leading space, and renders a compact constructor as `Visit()`. Types come from the source tokens (`Map<String, List<Integer>>` keeps its spacing). Parameter annotations are left out of signatures for readability; the symbol's own annotations are a separate list.
  - **`kind` is an enum (`SymbolKind`), and `isTest` is `test`**: the CHECK constraint's values are a closed set (JAVA-7), and the record component reads as `symbol.test()`.
  - **Problems are positions only** (`line 7, column 23: syntax error`). JavaParser's messages quote the offending tokens, which could include a secret that survived redaction (OBS-3). At most 20 per file.
  - **Never throws:** a parser crash or `StackOverflowError` on pathologically nested input becomes `PARSE_FAILED` (ERR-4). This is the one place an `Error` is caught: per-file input, logged by type only.
  - **A parser per call** rather than per thread: JavaParser isn't thread-safe and building one is cheap, so nothing is shared at all.
  - **Keys:** erasure as written (`List<Owner>` → `List`, `java.util.Map.Entry` keeps its qualifier, `T` stays `T`), varargs as arrays (`find(String[])`), constructors as `pkg.Type#Type(...)`, and a compact constructor takes the record components. Overloads get distinct keys.
  - **Test code:** under `src/test/`, or the symbol or an enclosing type has a test annotation by simple name (so `@SpringBootTest` marks its `@BeforeEach` helpers too).
  - **Not symbols in M2:** local and anonymous classes, enum constants (and their bodies), initializer blocks, annotation members, record components. The schema has no kind for them and nothing in M2-M4 needs them.
- Golden tests (TEST-3): 9 fixtures in `src/test/resources/golden/java` (plain class with Javadoc, comments and multi-variable fields; nested, inner, local and anonymous classes; enum with constant bodies and a record with compact and canonical constructors; interface with default and static methods and a nested `@interface`; a Spring controller with a multi-line `@GetMapping`; a JUnit class; generics, overloads, varargs and arrays; default package; a syntax error). Every snapshot reviewed by hand against its fixture. Regenerate with `./mvnw -q test -Dtest=JavaParserGoldenTest -DupdateGolden=true`, then review the diff. Snapshots are written LF on every OS.
- Tests: also `JavaParserCodeParserTest` (path-based test detection, annotated method in a plain class, current syntax: sealed types, record patterns, unnamed variables, text blocks; empty file; problems never quote the source; problem cap; 50,000-deep nesting → `PARSE_FAILED`; overload and constructor keys) and `ParsedFileTest` (parent indexes, status invariants, line ranges).
- Verified: `./mvnw clean verify` green (433 tests, 2 symlink tests skipped on Windows); the TEST-8 coverage gate now applies to `indexing.internal.parsing` and passes (about 99% of lines). No API change, so OpenAPI and frontend types are unchanged.
- Next: step 6 (identifier splitting and symbol-aware chunking).

## 2026-11-16 — M2 (session 2, cont.): step 6
- Did: `IdentifierSplitter` (`split`, and `terms` for the identifiers in a text) and `SymbolChunker` (version `chunk-1`) with its `Chunk` record, all pure, in `indexing.internal.domain`. Chunks carry the lines, the owning symbol's index, the header, the content, the search text (header + content + split identifiers, for `to_tsvector('simple', …)` in step 7) and `ceil(chars / 4)` tokens.
- Choices / deviations from the step text (architecture §7.1 updated):
  - **The type header chunk keeps the type's shape.** Each multi-line method, constructor or nested type becomes one line, its signature followed by `…`, at its own indentation. Javadoc, fields and comments stay. Single-line members, such as abstract methods, stay as written. "What does OwnerService offer?" can then be answered from one chunk.
  - **No duplicate whole-type chunk.** A small type whose header chunk elided nothing (`enum Mode`, an annotation type) gets one chunk, not two identical ones, which would only skew retrieval.
  - **Header for a type chunk:** `path · package · type signature`, the step's member format without the member. The default package leaves out its segment. A nested member's header uses its immediate type.
  - **Java that declares nothing** (`package-info.java`, a file of imports) is chunked as text, like `PARSE_FAILED`, so it stays searchable. **Step 7 must not require ≥ 1 symbol per `OK` Java blob** (step 7, validation phase), or every `package-info.java` would fail its revision.
  - **The splitter stays internal for now.** The plan has M3 queries use the same splitter, but ARCH-3 allows only interfaces, records, enums and events in a module API. M3 has to expose it, e.g. through an interface method in the indexing API.
  - `terms` skips identifiers that are one word in any case (`id`, `Owner`): `to_tsvector('simple', …)` lowercases on its own.
- Golden tests: `ChunkerGoldenTest` writes `*.chunks.json` next to each fixture (lines, symbol, tokens, header, content), and a new `LongMethods.java` fixture (a 131-line member, so windows 8–87 and 78–138; a 141-line type, so no whole-type chunk). Reviewed by hand. Regenerate with `./mvnw -q test -Dtest=ChunkerGoldenTest -DupdateGolden=true`.
- Tests: `IdentifierSplitterTest` (the plan's five examples plus acronyms, digits, `$`, dots and non-ASCII; `terms` dedupes and skips single words), `SymbolChunkerTest`:
  - window arithmetic (exact fit, one line over, the end of the file, empty)
  - text windows and every fallback to them
  - the 120 vs 121 line edge
  - headers, header-chunk elision, the small-type rule and its dedupe
  - symbols past the end of the file rejected
  - search text and token estimate
- Verified: `./mvnw clean verify` green (476 tests, 2 symlink tests skipped on Windows; coverage gate met). Step 7's validation rule changed in the milestone doc from "≥ 1 symbol per `OK` Java blob" to "≥ 1 chunk".
- Next: step 7 (indexing orchestration: blob reuse, batching, READY).

## 2026-11-16 — CI fix: gitleaks
- CI's `secrets` job (gitleaks, full history) had failed since the step 4 commit `3c95018`. Its 7 findings were all the fake secrets in `SecretRedactorTest` (AWS, Google, private-key blocks, a generic token), the fixtures that check the redactor catches them. Nothing real leaked. My miss: the steps 3 to 6 hand-offs ran `verify` but not the gitleaks pre-check M1 used.
- Fix:
  - The test now builds every fake secret from pieces at runtime (`"AKIA" + "IOSF…"`, `"-----BEGIN RSA " + "PRIVATE KEY-----"`), so no source line has a secret's shape.
  - `.gitleaksignore` lists the 7 historic findings by exact fingerprint (commit:file:rule:line), not by path or rule, so a real secret anywhere still fails CI. History can't be rewritten (CLAUDE.md).
- Verified: gitleaks 8.30.1 (CI's image) over all 31 commits and over `backend/src` finds no leaks; `./mvnw clean verify` green (476 tests).
- From now on, every step's verification includes the gitleaks scan.

## 2026-11-17 — M2 (session 3): step 7
- Did: indexing orchestration.
  - `POST /api/projects/{projectId}/index-jobs {ref}`: 202, `Location: /api/jobs/{id}`, body `{jobId}` (API-4).
  - `IndexJobService`: policy first, then resolve the ref, then submit.
  - `IndexRevisionJobHandler` (`INDEX`): snapshot, then the ingestion pipeline, then parse and chunk the new blobs, then batched writes.
  - `IndexWriter`: one short transaction per batch, plus start and finish. `IndexingQueries`: JdbcClient plus batched inserts.
  - `IndexToolchain`: parsers, pipeline and config hash. `IndexingProperties`: `devmind.indexing.batch-size`, 500.
  - Public `RevisionReadyEvent`, published in the transaction that marks the revision READY.
- Owner decisions (asked before building, CLAUDE.md "don't guess on public module APIs"):
  - **Source in the job payload** (`{ref, sourceType, sourceLocation}`), captured at submit after the owner check. The handler runs without a user and needs no new project API. Projects aren't editable in v1.
  - **`SourceSnapshotProvider.resolve(source, ref)`** (new, returns `RefResolution`). Local repos are resolved in place; remote ones with one `ls-remote` from a throwaway bare repo (redirects off, no download). This fixes a plan bug: with the planned `ref` key for remote sources, `JobApi.submit` returns the existing SUCCEEDED job, so a moved branch could never be re-indexed. The key is now `commit:configHash` for every source.
  - **422 / 503 at submit** through new shared `UnprocessableException` and `UnavailableException`, mapped in `ProblemDetailsAdvice`. A rejected ref or source is 422 with the `SourceProblem` code; a transient failure is 503.
- Choices / deviations from the step text:
  - A local job's payload carries the resolved SHA, so it indexes exactly the commit its key names. A remote job keeps the ref as given, so the clone stays shallow (a SHA would fetch full history, step 3). If the branch moves between submit and run, the revision row is keyed by the commit actually indexed.
  - **IDs are pre-allocated** (`nextval` on the identity sequences, `INSERT … OVERRIDING SYSTEM VALUE`). Blobs, symbols with their parent links, and chunks with their symbol links all go in JDBC batches: a few round trips per batch, none per row (DB-8).
  - **A blob is written together with its symbols and chunks, in one transaction.** A stored blob is therefore always complete, which is what makes retries resume safely. Concurrent runs that race on the same blob: `ON CONFLICT DO NOTHING`, and the loser looks up the winner's row.
  - **Stale chunks are rebuilt.** A reused blob whose chunks came from another chunker version has its symbols and chunks deleted and rebuilt (the step 1 note).
  - **Validation:** `revision_file` count = files kept, and no non-empty file is without a chunk. That's broader than the step text's "every OK Java blob" (step 6), and an empty file has none. "Every blob has `parse_status`" is already a NOT NULL constraint. A failed check marks the revision FAILED with `index-incomplete`.
  - **Stats** from the database: `filesKept`, `symbols`, `chunks`, `parseFailures`, `redactions`. They're right however many attempts a run took. `blobsNew` and `blobsReused` describe the last attempt; `encodingFallbacks` was added.
  - Blobs with no parser get `parser_version = none` and `parse_status = SKIPPED`.
- Found (not fixed, for later):
  - **Chunk headers include the file path, but chunks belong to content-addressed blobs.** A file that's moved or copied unchanged reuses the old chunks, header path included. Retrieval (M3) should take the path from `revision_file` for the requested revision and not trust the stored header's path, e.g. by storing headers without the path. To decide in M3, before embeddings are built from headers.
  - **`file_blob.content_hash`'s comment in V3 says "before redaction"**; the hash is of the redacted content (step 4 row 9), which is right: it's the stored text's identity. The applied migration can't be edited (DB-1); recorded here.
  - A job that fails on its last attempt leaves its revision INDEXING. Step 8's revision list will show it as such; a cleanup isn't in M2.
- Tests:
  - `IndexRevisionJobHandlerTest` (Testcontainers; a fixture repo with 5 kept and 4 excluded files; batches of 2 in the test profile):
    - commit A → READY with exact stats and the event
    - redacted content, symbol parent links, `package-info` as a text chunk
    - re-indexing A → no new rows
    - commit B changing 1 file → `blobsNew = 1`, `blobsReused = 4`
    - a syntax error → READY with `parseFailures = 1` and text chunks
    - a crash after batch 1 → INDEXING with 2 files, then the retry ends with exactly the rows of an uninterrupted run
    - stale chunks rebuilt, not duplicated
    - permanent failures for a missing ref and a bad payload
    - progress per batch
  - `IndexJobControllerTest`: 202 + Location + QUEUED job; the same job for `main` and its SHA, a new one after the branch moves; 422 `ref-invalid` and `ref-not-found`; 422 `source-location-not-allowed`; 400; 404 for a stranger before any source check.
  - Authz matrix: a new `OwnerScopedCommand` kind (body, stranger 404, owner past authorization).
  - `ProblemDetailsTest` for 422 and 503; `resolve` tests for local, remote (`ls-remote`, peeled tag, SHA prefix, nothing left behind) and the service boundary; `IndexRequestTest`.
- Also: `JobRunnerTest.claimsNothingOfATypeWithoutAHandler` used `INDEX` as its type without a handler; it now uses `ANALYSIS` (handler in M5).
- DB-6: the new queries are covered by the Testcontainers tests above. Their `EXPLAIN` check moves to step 10, on PetClinic-sized data, where it means something.
- Verified: `./mvnw clean verify` green (503 tests, 2 symlink tests skipped on Windows; coverage gate met); OpenAPI and frontend types regenerated, `format:check` clean; gitleaks (CI image) over history and `backend/src` clean.
- Next: step 8 (read APIs: revisions, file tree, source slices, symbol search).

## 2026-11-18 — M2 (session 4): step 8
- Did: the revision read API, `RevisionController` → `RevisionReadService` → `RevisionQueries`:
  - `GET …/revisions`: paginated, newest first, every status; `stats` is null until a run finishes.
  - `GET …/{sha}/files?path=`: direct children, directories first, then by name, case-insensitively.
  - `GET …/{sha}/file?path=&from=&to=`: a source slice.
  - `GET …/{sha}/symbols?q=&kind=&page=&size=`: search.
  - `GET …/{sha}/symbols/{symbolId}`: detail plus direct members.

  Every call checks the project policy first (SEC-1), reads one explicit READY revision through `revision_file` (DB-7), and echoes the full SHA (API-7).
- Owner decision: **`code_symbol.public_id`** (V4, `gen_random_uuid()` default plus a unique index). Symbols are addressed by UUID like projects and jobs (API-5). Existing rows were filled by the default, so no re-index was needed.
- Choices / deviations from the step text:
  - `{sha}`: a full SHA or a ≥ 7-character prefix (`[0-9a-f]{7,40}`, else 400).
    - A prefix matching several commits → 409 `revision-ambiguous`.
    - A commit with no READY revision → 409 `revision-not-ready`.
    - No match → 404 `revision-not-found`.
    - A commit indexed under several index configs → the most recently READY revision.
  - **Directory listings are capped at 1000 entries** with a `truncated` flag rather than paginated: the tree loads one directory at a time (step 9), and a directory that big is an outlier. A path that's a file, missing, or malformed (`..`, `//`) → 404 `directory-not-found`; leading and trailing slashes are ignored.
  - **Source slices:** without `to`, the slice runs to the end or 2000 lines, whichever comes first; a `to` past the end is cut to the end. A start past the end, `to < from`, or a span over 2000 lines → 422 `line-range-invalid`. An empty file reads as `from = to = 0`. Content is as stored, so it's redacted (SEC-5).
  - **Search:** pg_trgm's `%` operator with `similarity_threshold` set to 0.4 for the read transaction only (`set_config(…, true)`), so the GIN trigram index can serve it. That's instead of `similarity() >= 0.4`, which can't use the index. Exact name or qualified-name matches first, then by similarity, qualified name, path. A blob at two paths gives one hit per path (same `symbolId`).
  - **Symbol detail:** the first of the blob's paths in the revision; children at the same path. `parentId` is the enclosing type's `symbolId`.
  - **One stats type:** `RevisionStats` (domain) is what the indexer writes and the API reads; the handler's map became this record.
  - `SourceLines` is the single definition of lines (the chunker uses it too).
  - Authz matrix: a new `RevisionScoped` kind. The stranger gets `project-not-found`; the owner gets past the project check, since the matrix indexes nothing.
- DB-6: the search, directory and totals queries are covered by Testcontainers tests. Their `EXPLAIN` on PetClinic-sized data is in step 10 (noted in step 7 too).
- Tests: `RevisionControllerTest` over a fixture repo indexed for real:
  - revisions: list order and stats; prefix plus full-SHA echo; not ready, ambiguous, unknown and malformed SHAs
  - files: root and subdirectory listings with and without slashes; 404s, including `..` paths
  - source slices: whole file, range, clamp, the 2000-line cap, bad ranges, empty file, redacted content
  - symbols: exact-first search with location, typo tolerance, kind filter, qualified name, paging, validation; detail with members and parent; unknown and malformed IDs
- Verified: `./mvnw clean verify` green (528 tests, 2 symlink tests skipped on Windows; coverage gate met); OpenAPI and frontend types regenerated, `format:check` clean; gitleaks (CI image) over history and `backend/src` clean.
- Next: step 9 (UI: indexing status, file tree, code viewer, symbol search).

## 2026-11-19 — M2 (session 5): step 9
- Did: `features/explorer` (lazy, under `/projects/:projectId`) and `shared/code-viewer`.
  - **Project page:** source, a revisions table (status tag in words, short SHA linking to the explorer, stats), and an "Index" dialog for a ref. Job progress shows the phase, `done / total`, a bar, and failures in words per `errorCode`. When a job succeeds, the revision list reloads.
  - **Explorer page** (`/projects/:projectId/revisions/:sha`): symbol search and a lazy PrimeNG tree on the left, the code viewer on the right, and breadcrumbs.
  - **`CodeViewer`** (CodeMirror 6): read-only, Java highlighting, line numbers offset by `firstLine`, a line-range highlight decoration, scrolls to it. Content goes in as editor text only (SEC-9, FE-12).
  - **`ExplorerApi`** (FE-8): `pollJob` = `timer(0, 1500)` + `switchMap` + inclusive `takeWhile`. `ProjectStore` and `ExplorerStore` hold signals (FE-3).
  - The project list's names now link to the project page. New dependencies: `@codemirror/state`, `view`, `language` and `lang-java` (latest, each released over two weeks earlier).
- Choices / deviations from the step text:
  - **The URL is the state of the open file.** Tree clicks, symbol clicks and deep links (`?path=&from=&to=`) all navigate, and one effect shows what the URL names, so M4's citation chips only need to build that URL. Route and query params bind to inputs (`withComponentInputBinding`; `paramsInheritanceStrategy: 'always'` so child pages get `:projectId`).
  - **Long files:** a link past line 2000 reads from 100 lines above the range, and the viewer numbers lines from the slice's start.
  - **Both pages live in one feature, `explorer`:** FE-5 forbids features importing each other, and the project page and explorer share the API.
  - **States (FE-10):** loading, empty ("No files", "Nothing indexed yet"), error with retry, and the revision states not-ready, ambiguous and not-found. The 404 and 409 from revision reads are handled locally, not toasted (`LOCALLY_HANDLED_STATUSES`).
  - Stale responses are dropped: a slower file or search answer can't overwrite a newer one.
  - A CSS-grid split instead of PrimeNG Splitter, for a fixed, simple layout. Resizing can come later.
- Found and fixed on real data:
  - **Search ranking.** PetClinic's controller is `OwnerRestControllerV1`, so `OwnerRestController` only matches fuzzily, and with ties ordered by qualified name, a test field ranked above the class.
  - Ties now order main code before test code, then types before members (`RevisionQueries`, step 8's query).
  - `RevisionControllerTest.ranksMainCodeAndTypesFirstAmongEquallySimilarNames` checks it; I confirmed it fails without the tiebreak.
- Smoke run on the dev stack (compose DB, `local` backend, `ng serve` proxy), as the demo user, PetClinic at the pinned SHA `5180cc9`:
  - create the project → `POST index-jobs` (202) → poll → SUCCEEDED in about 1 s
  - stats: 142 files kept; 2 binary and 10 by extension excluded; 792 symbols, 839 chunks, 0 parse failures, 2 redactions, 1 encoding fallback
  - tree, source slice and symbol search all answer as the UI uses them
  - the SPA serves deep-link URLs
  - The project stays in the local DB for the browser check.
- Pre-existing: the initial bundle is over its 500 kB *warning* budget (637 kB on `main` before this step; 665 kB now, the extra mostly router input binding). The error budget is 1 MB. CodeMirror and the tree are in the lazy `explorer-routes` chunk (463 kB). Trimming the initial bundle (PrimeNG theme, toast) is a separate task.
- Tests: `explorer-api.spec` (polling stops after SUCCEEDED, FAILED and CANCELLED, emits the terminal state last, and stops on a failed poll), `explorer-store.spec` (deep-link parsing; revision states from 404/409 codes; lazy expand once; deep link → read start, `firstLine`, highlight; out-of-order answers; search), `symbol-search.spec` (300 ms debounce, trim, no repeats), `project-store.spec` (index → poll → revisions reload; rejected ref), `code-viewer.spec` (text not markup, read-only, offset numbers, highlighted lines). 45 frontend tests.
- Verified: frontend lint, `format:check`, tests and build; backend `./mvnw clean verify` green (529 tests); gitleaks over history, `backend/src` and `frontend/src` clean.
- **Open:** the step's done-when is a browser click-through (index → progress → tree → file → search → lines). The API flow behind it is verified above; the owner still has to click through it. Tick the tracker after that.
- Next: step 10 (PetClinic end to end, EXPLAIN checks, close M2).

## 2026-11-20 — M2 (session 6): step 10
- Did: indexed PetClinic end to end through the compose stack, then ran the exit checks.
  - New `deploy/compose.targets.yaml`, an optional override. It bind-mounts `D:/dev/targets` read-only at `/targets` (override with `DEVMIND_TARGETS_DIR`, `create_host_path: false`) and sets `DEVMIND_INGESTION_ALLOWEDROOTS=/targets`. It's a separate file so `compose.yaml` still starts on a machine without the targets folder. The command is in `CLAUDE.md`.
  - Rebuilt the stack: it was still on the pre-M2 image.
- **Pinned SHA `5180cc9`** (project source `/targets/spring-petclinic-rest`): READY in 1537 ms.
  - 142 files kept; 2 binary and 10 by extension excluded
  - 792 symbols, 839 chunks, 0 parse failures, 2 redactions, 1 encoding fallback
  - same counts as the step 9 smoke run through the `local` profile
- **Re-index, same SHA:** a no-op. Submitting the full SHA and the prefix `5180cc9` both returned the original job (`a70edd5c`, SUCCEEDED). The revision kept its `readyAt`, and the revision, file, blob, symbol, chunk and job row counts didn't change.
- **Second SHA, the parent `d350090`:** READY in 332 ms; `blobsReused` 133, `blobsNew` 9. `git diff --stat d350090 5180cc9` lists exactly 9 changed files. The 9 new blobs added 117 symbols and 154 chunks; nothing else was re-parsed.
- **Milestone lookup:** `OwnerRestController` → `OwnerRestControllerV1` (CLASS) first, then V2. Its qualified name is `org.springframework.samples.petclinic.rest.controller.v1.OwnerRestControllerV1`, file `src/main/java/.../rest/controller/v1/OwnerRestControllerV1.java`, lines 51–203.
  - Checked against `git show 5180cc9:<path>`: line 51 is `@RestController` (the first annotation), and 203 is the closing `}` and the file's last line. The slice API returns the same lines with `lineCount` 203.
  - The class Javadoc (47–49) sits outside the range because a blank line separates it, as the golden tests expect.
- **Spot check, 5 symbols picked by `md5(qualified_name)`:** all 5 ranges are exact against the git text, each from the first annotation or declaration line to the closing `}` or `;`.
  - `OwnerRestControllerV1Tests#testGetOwnerPetSuccess` 559–571
  - `BaseEntity#id` 33–35
  - `OwnerRestControllerV1Tests#testUpdateOwnerError` 306–316
  - `UserRepository#save` 8
  - `Role` 12–39
- **Known limitation: generated code (step 10.6).** The controllers implement `OwnersApi` and the other `*Api` interfaces. openapi-generator writes those into `target/` from `src/main/resources/openapi.yml`; they're not in git and aren't indexed (0 `*Api.java` at the SHA, and an INTERFACE search for `OwnersApi` finds nothing). `OwnerRestControllerV1` carries only `@RequestMapping("/api")`, because the per-endpoint mappings are in the generated interface. M5 will see unresolved `IMPLEMENTS` edges. M8 has to take mappings from the OpenAPI spec (already noted in `evaluation/targets.yaml`).
- **DB-6, `EXPLAIN (ANALYZE)` on PetClinic data** (1701 symbols, 426 revision files, 2 revisions):
  - symbol search + count: 3.5 ms / 4.0 ms
  - directory listing, root and deep: 0.3 ms / 0.2 ms
  - revision totals: 0.7 ms
  - All use seq scans at this size. The totals subqueries already use index-only scans on `code_chunk_blob_idx` and `code_symbol_blob_idx`.
  - With seq scans off, the indexes are usable: `revision_file_pkey` (revision, path) for the revision filter and the path prefix. The search predicate becomes a BitmapOr over `code_symbol_name_trgm` (`=` and `%`) and `code_symbol_qname_trgm` (`=`); pg_trgm 1.6 supports `=` in GIN. Revisit at the M3 dataset size.
- **What fought me: two job workers on one database.** The `local` backend from session 5 was still running against the compose database. It claimed the first INDEX jobs and rejected `/targets/...` (`source-location-not-allowed`), since its only root is `D:/dev/targets`. The container had resolved the ref fine at submit time. That's correct SEC-2 behaviour, but which instance runs a job decides whether it's allowed. Same single-instance assumption as the clone directory. Noted in `CLAUDE.md`; no code change in M2. If several instances ever share a database, roots need to agree, or jobs need routing.
- Exit checklist: everything is ticked except the UI line.
  - Symlink-escape tests: skipped on Windows, but CI on `main` (`aeacdd6`, ubuntu) ran all 529 tests with 0 skipped.
  - Authz matrix: step 8.
  - The UI line is still open. It needs the owner's browser click-through from step 9 (index → progress → tree → file → search → lines). The data for it is in the compose stack now: project "spring-petclinic-rest (compose)" at http://localhost:8088.
- Not changed: no Java or frontend code this step, so no `./mvnw verify` rerun. The last green run was step 9's.
- Next: owner click-through; then "Current milestone" → M3 in `CLAUDE.md` and tag `m2`.

## 2026-11-21 — M3 (session 1): step 1, embedding port
- Bookkeeping first. Tag `m2` exists on `06c254d`, so "Current milestone" in `CLAUDE.md` now says M3. The M2 UI exit line (PLAN.md M2, and steps 9–10 in the M2 tracker) is still unticked: only the owner's browser click-through can tick it.
- The M3 plan's migration numbers were stale, because M2 used V3 and V4. They now read: M3 `V5__embeddings`, `V6__evaluation_run`; M4 `V7__llm_call`, `V8__conversation`; M5 `V9__symbol_edge`, `V10__analysis`; M7 `V11__tool_call`.
- Did: the new `ai` module.
  - Public API: `EmbeddingPort` (`model()`, `embedDocuments`, `embedQuery`), `EmbeddingModelRef(provider, name, dimensions, digest)`, and `EmbeddingUnavailableException`. It extends the shared 503 type, with codes `embedding-unavailable`, `embedding-model-not-found` and `embedding-invalid-response`.
  - `OllamaEmbeddingAdapter` in `ai.internal.embedding`: `POST /api/embed` in batches (`batch-size` 16), `GET /api/tags` for the digest. A JDK `HttpClient` with connect and read timeouts (5 s / 2 min), HTTP/1.1, and no redirects.
  - `EmbeddingProperties` (`devmind.ai.embedding.*`): ADR-0006's model, 1024 dimensions and query prefix. The base URL must be absolute `http`/`https`, with no user info, query or fragment.
  - Metrics `devmind.embedding.latency` and `devmind.embedding.texts`, tagged `kind=document|query`.
- Choices / deviations from the step text:
  - **`RestClient`, not Spring AI.** The plan allows either. Spring AI's Ollama module pulls in `spring-webflux`. Its 2.1 line targets Framework 7.1, but this app runs on 7.0.10. Two endpoints of plain JSON don't justify that. ADR-0006's ports are unchanged, and ARCH-8 still confines any SDK to `ai.internal`.
  - **The app starts without Ollama.** The model is resolved on first use and cached, and an `ApplicationRunner` tries it at startup:
    - wrong vector length → the app refuses to start (a configuration error);
    - server unreachable → WARN, and the explorer keeps working.
    - The plan said "fail fast"; that now holds only for the dimension, the one failure that can't fix itself. A failed resolution isn't cached, so the next call retries.
  - **No retries in the adapter.** The INDEX job retries with backoff (ERR-3). A failed query embedding will degrade retrieval, not fail it (step 4).
  - `provider: ollama | fake`. With `fake` (the `test` profile), main code registers no adapter, and `@IntegrationTest` imports `FakeEmbeddingConfiguration`.
  - `FakeEmbedding` (test sources) hashes split identifier words into signed buckets, then L2-normalizes. Shared words give a higher cosine similarity, so step 3's vector-ranking tests mean something. A text with no words gets a fixed unit vector, because pgvector's cosine distance is undefined for a zero vector.
  - Compose: the backend gets `DEVMIND_AI_EMBEDDING_BASEURL=http://host.docker.internal:11434`, plus `extra_hosts: host-gateway` for Linux. Ollama's port isn't published.
  - Threat model: new T17 (model endpoint or model swap), and a note on `host.docker.internal` under the assumptions.
- **Found: `mxbai-embed-large` has a 512-token context** (`/api/tags` → `context_length: 512`). The adapter sends `truncate: true`, so Ollama silently cuts long inputs. Member chunks run up to 120 lines and window chunks to 60, so many are well over 512 tokens (~4 chars per token). Only their beginning gets embedded. M0's spot check used 40-line chunks. Lexical search still covers the whole text. Measure it in step 2: count chunks over ~2,000 characters, and check what it does to vector recall in Experiment A before changing chunking (AI-10).
- Tests: `OllamaEmbeddingAdapterTest` runs against a stand-in Ollama (JDK `HttpServer`, loopback only). It covers digest resolution and caching, the dimension guard, startup without a server, retry after a failed resolution, a missing model (tags listing and 404), batching with prefixes and order, no call for an empty list, a real read timeout, too few vectors, a length change after resolution, and the metrics. `EmbeddingPropertiesTest` checks the conditional wiring and the validation, and loads the shipped `application.yaml`, because test property values get trimmed and would hide a lost trailing space. `FakeEmbeddingTest` covers determinism, ranking, splitting, and the no-words vector.
- Verified: those 25 tests, plus `ArchitectureTest` and `ModularityTest`, green. `./mvnw -o verify -DskipTests` is green (compile with Error Prone and NullAway, Spotless, Checkstyle, Modernizer).
- 2026-11-23, with Docker up: `./mvnw clean verify` green, 554 tests (529 + 25), 2 skipped (the Windows-only symlink skips). gitleaks clean: full history (45 commits) and `backend/src`, uncommitted files included. One gotcha: in PowerShell, `-v "$PWD:/repo"` mounts an empty directory, and gitleaks then reports "0 commits scanned … no leaks found". Pass the absolute path.
- **Not verified yet:** the step's done-when, the app starting against local Ollama with the guard passing. Outside the app, Ollama answers with digest `4688361…83dd8` (matches ADR-0006) and 1024-length vectors.
- **Open question (AI-2):** "every model call goes through the ports and writes an `llm_call` row." Embedding calls are model calls, but `llm_call` arrives in M4 (`V7`), and its `prompt_id`/`prompt_version` columns don't fit embeddings. Re-indexing PetClinic is ~60 batches. Proposal: embeddings report through metrics plus the revision stats (`embeddingsNew`, `embeddingMs`, step 2) and don't write `llm_call` rows. Then amend AI-2 to cover chat calls only. Owner to decide before M4 step 1.
- Next: owner runs the checks above. Then step 2: `V5__embeddings.sql` and the embedding phase in indexing.

## 2026-11-23 — M3 (session 2): step 2, embeddings in indexing
- Step 1 is committed (`c48ae60`) and ticked in the M3 tracker.
- Did:
  - `V5__embeddings.sql`: `embedding_model` (unique provider, name and digest) and `chunk_embedding` (`vector(1024)`, PK chunk + model, model FK index, HNSW `vector_cosine_ops`). Both cascade from the chunk, so deleting a project removes its vectors (`SchemaTest`).
  - The embedding phase in the INDEX handler runs after the file batches and before validation:
    - it pages through the revision's chunks that have no vector for the active model (keyset on chunk ID);
    - it embeds `header + "\n" + content` outside any transaction, then inserts the page in one short transaction (SPRING-2);
    - it reports progress phase `embedding` and heartbeats after every page.
  - Validation now also fails the revision if any of its chunks has no vector for the model.
  - Stats: a new `embeddings` block, `{model, embeddingsNew, embeddingsReused, embeddingMs}`. It's nullable, so stats that M2 runs stored still read (`RevisionStatsTest`). The revision API response is unchanged, so neither `openapi.json` nor the frontend types change.
- Choices / deviations from the step text:
  - **The config hash has the model's `provider/name@digest`, not its row ID.** That's the same identity as the row's unique key, and it doesn't change from one database to another. M2 revisions hashed `none`, so re-indexing a commit creates a new revision. That revision reuses every blob, symbol and chunk and embeds them all.
  - **The model row is registered on first use, not at startup** (`ActiveEmbeddingModel`). This matches step 1: the app starts without Ollama. While the server is down:
    - submitting an index job returns 503 (`embedding-unavailable`), because the job key needs the model;
    - a running job returns a retryable failure and resumes from the vectors it already stored (ERR-3).
    - A model whose dimension isn't 1024 is refused before anything is written.
  - **`embedding-batch-size: 64`, below DB-8's 500 rows.** On CPU 500 chunks take ~13 min, longer than the 5 min job lease, and a crash would lose all of that work. 64 chunks take ~100 s.
  - Vector inserts use `ON CONFLICT DO NOTHING` through an `INSERT … SELECT` on the chunk. A concurrent run, or a chunk rebuilt in the meantime, doesn't fail the batch.
- Tests (fake embedding, Testcontainers):
  - every chunk is embedded, and the stored vector is the fake's for header + content;
  - a commit that changes one file embeds only the new blob's chunks; re-indexing a READY revision embeds nothing;
  - the same model name with another digest gives a second READY revision that reuses blobs and chunks, with new vectors, and the old vectors stay;
  - the model failing on the second page gives a retryable outcome with the first page kept, and the retry embeds only the rest;
  - a server that's down at the start creates no revision;
  - a 768-d model is refused;
  - the existing crash/resume test also compares vectors;
  - schema: the dimension check, one vector per chunk and model, and the model's unique key.
- **Owner to run (the done-when):** re-index PetClinic against local Ollama, then record the stats here. See the hand-off message for the commands and SQL: stats, the EXPLAIN of the unembedded-chunks query (DB-6), and the count of chunks over 2,000 characters (step 1's 512-token finding).
- Verified: `./mvnw -o clean verify` green, 563 tests, 2 skipped (the Windows symlink skips). gitleaks clean on history (46 commits) and on `backend/src`. The first run failed because `SessionCookieTest` builds its own context without the fake. Indexing now needs an `EmbeddingPort`, so that context couldn't start; the test now imports `FakeEmbeddingConfiguration` too.

## 2026-11-29 — M3 (session 3): steps 2–8, retrieval, evaluation, Experiment A
Done in one session by an AI assistant at the owner's request. Nothing is committed: the commit split and messages are in the hand-off.

- **Step 1 done-when:** the `local` backend started against local Ollama, and the guard passed ("mxbai-embed-large ready: 1024 dimensions", digest `4688361…83dd8`, as in ADR-0006).
- **Step 2 done-when, PetClinic re-indexed with real embeddings** (revision 4, 142 files, 839 chunks):
  - The first attempt embedded **839 chunks in 13 min 26 s (~0.96 s per chunk)**. The M0 projection was ~1.6 s per text, ~22 min.
  - That attempt then failed in `finish()` with `NoClassDefFoundError: RevisionStats$EmbeddingStats`, three times until `lease-expired`. Cause: my own Maven builds recompiled `target/classes` while `spring-boot:run` was loading classes from it. Lesson: **never build while the app runs from `target/`**; run a copied jar instead.
  - The resubmitted job (`335b3603`) reused all 839 vectors: `embeddingsNew 0, embeddingsReused 839, embeddingMs 17`, 231 ms in total.
  - The injection commit `4fd1e36` was indexed by the eval runner (revision 8). It reused everything but the changed file.
  - The DB-6 `EXPLAIN ANALYZE` of the unembedded-chunks query: merge anti join on the two primary keys, then a nested-loop semi join on `revision_file_blob_idx`, 1.9 ms.
  - **57 of 839 chunks (6.8%) are longer than 2,000 characters**, so only their start is embedded (512-token window). The median is 406 characters and the longest 6,971.
- **Steps 3–4, the `retrieval` module:**
  - Lexical retriever: AND via `websearch_to_tsquery`; OR fallback below 10 hits, with stop words dropped (step 7).
  - Vector retriever: the query is embedded before the transaction opens; HNSW `ef_search` and `iterative_scan` are set per transaction.
  - Symbol retriever: exact match on name, qualified name, symbol-key prefix or `.Type#member` suffix, else trigram ≥ 0.4; the more specific term wins among exact matches.
  - The retrievers run in parallel on virtual threads under one 60 s deadline, plus `statement_timeout`. A failed retriever is reported and left out.
  - RRF with k 60, deterministic tie-breaks. The packer merges overlapping chunks of the same symbol, re-sliced from the file.
  - `RetrievalApi`, plus `POST /api/projects/{projectId}/retrieve` (owner-only, 40 lines per item, no internal IDs).
  - `IndexingApi` was added to the indexing public API (ready revision under the current config, search terms, missing paths, submit). A revision READY only under an older config answers `409 revision-outdated`.
- **Step 4 done-when, the debug endpoint on 5 PetClinic questions** (revision `5180cc9`, the step-7 defaults; top 3 items, L/V/S = lexical, vector, symbol ranks):
  - "Where is the REST endpoint that returns a single owner by its id implemented?" 12 items, 5,496 tokens, 231 ms. E1 `OwnerRestControllerV1#getOwner(Integer)` 89-97 (L29 V1); E2 `#addOwner` (L28 V3); E3 `db/postgres/data.sql` 1-60 (L1).
  - "How are visits validated before they are saved?" E1 `VisitRestControllerV1#listVisits()` (L7 V15); E2 `Pet#setVisitsInternal` (L3 V24); E3 a test, `AbstractClinicServiceTests#shouldInsertVisit` (L21 V8). Weak: none of the top 3 validates anything; this question isn't labelled, so it isn't scored.
  - "What does ClinicServiceImpl.savePet do?" E1 the `ClinicServiceImpl` type (L1 V5 S1, exact); E2 `ClinicService`; E3 `ClinicServiceImpl#savePet(Pet)` 212-217 (L10 V1 S4, exact). Sensible, but the method should outrank its class. The dotted `Type.member` form doesn't hit the `Type#member` exact rule (see Later).
  - "Which database does the application use by default?" E1 `readme.md` 101-210 (L1 V1); E2 `src/main/resources/application.properties` 1-50 (L2 V2), the right answer; E3 the test `application.properties`.
  - "OwnerRestControllerV1" E1 the type (S1, exact); E2 its constructor (S2, exact); E3 `OwnerRestControllerV1Tests` (L1).
  - An unknown revision answers 404 `revision-not-found`.
- **Step 3.2, HNSW vs exact search:** the 5 real query vectors gave identical top 10s. At this size the planner does an exact top-N sort (3.1 ms) instead of using the HNSW index, so no filter starvation.
- **Step 5, the `evaluation` module** (`eval` profile only):
  - Dataset loading and validation (YAML, unknown keys fail), and an expected-path check against the indexed revision.
  - `EvidenceMatcher`, then Recall@5/@10, full recall@10, MRR and in-evidence recall, overall and per category, with counts; latency p50/p95.
  - JSON + Markdown reports whose header records the DevMind commit and dirty flag, dataset path, version and sha256, split, revisions with index config hashes, embedding model and digest, and the full `RetrievalConfig`.
  - An `evaluation_run` row (`V6`, owned by the project) per run.
  - The runner indexes any missing dataset commit as the configured owner (new identity API `UserDirectory`), and exits 1 if a retriever failed.
- **Step 6, Experiment A** (dataset v1, dev, 12 scored), Recall@5 / Recall@10 / MRR:
  - lexical-only 3/12 / 6/12 / 0.13;
  - **vector-only 9/12 / 9/12 / 0.49**;
  - symbol-only 1/12 / 1/12 / 0.08;
  - hybrid 6/12 / 8/12 / 0.39;
  - hybrid holdout 3/4 / 3/4 / 0.41.

  Hybrid lost to vector-only on v1: equal-weight RRF buried the single-retriever hits under long text windows that both retrievers rank moderately. Determinism: two hybrid runs were identical apart from timings.
- **Step 7:**
  - Failure analysis: ranking 4, recall 2 (secondary items), chunking 0, label 0. q010 may be ambiguous ("with the default profiles" isn't in the question). Left for the owner.
  - Two improvements, both lexical: stop words dropped from the OR terms, and `ts_rank_cd` normalization 1 (chosen from 0/1/2/8/16/32 on dev). With them hybrid on v1 dev reaches 8/12 / 10/12 / 0.47. q007 regressed (16 → 31).
  - Dataset v2: 37 questions (q021–q037), 8 holdout.
  - **New baseline (v2):** hybrid dev 16/24 / 20/24 / 0.46 vs vector-only 16/24 / 18/24 / 0.40; hybrid holdout 6/8 / 7/8 / 0.60.
  - Everything is in `evaluation/reports/experiment-a.md`.
- Other surprises:
  - `@ConfigurationProperties` can't bind `../x` to a `Path`: Spring's conversion goes through its resource loader. The eval paths are now strings, and `EvaluationPropertiesTest` binds the shipped `application-eval.yaml`.
  - Error Prone's `StringSplitter` flags `Pattern.split(CharSequence)` as well.
  - `Map.copyOf` iteration order changes between JVMs, which would make reports differ run to run. Rank maps are `EnumMap` copies.
- **Still open (owner):**
  - The AI-2 question from session 1 (embedding calls and `llm_call` rows), before M4 step 1.
  - A label review of q021–q037 and q010.
  - ADR-0007's revisit condition is met (hybrid Recall@5 0.67 < 0.8, ranking-dominated): reranker vs weighted RRF vs down-weighting text windows is an ADR decision.
- **Later:**
  - Make `Type.member` hit the symbol retriever's `Type#member` exact rule.
  - Weight or down-rank non-code text windows (`openapi.yml`, `data.sql`, `readme.md`) in fusion.
  - Revisit chunk sizes above the 512-token window.
- Verified: `./mvnw -o clean verify` green, **663 tests** (563 + 100 new), 2 skipped (the Windows symlink skips), with Error Prone, NullAway, Spotless, Checkstyle, Modernizer and the JaCoCo gate on the new `retrieval.internal` packages. Frontend `lint` and `build` green after `api:types`. gitleaks clean on history (54 commits) and on `backend/src`, `evaluation`, `docs` and `frontend/src` as uncommitted files.

## 2026-12-02 — M4 (pre-step 1): AI-2 decision
- **Owner decision on the AI-2 open question** (from M3 session 1): option A. Only chat calls (`ChatModelPort`) write `llm_call` rows. Embedding calls keep reporting through metrics and revision stats.
- The AI-2 rule text is unchanged. An "interim scope" note under the AI table in `coding-standards.md` records the decision.
- **Later:** revisit whether embeddings should be audited in `llm_call` (e.g. with a hosted embedding provider or for the M6 cost summary). That would need a new migration that makes the prompt columns nullable or adds a `kind` column.
- Unblocks M4 step 1: `V7__llm_call.sql` keeps `prompt_id`/`prompt_version` `NOT NULL`, as in the step text.

## 2026-12-02 — M4 (session 1): step 1, chat port, adapters, `llm_call` audit
Done by an AI assistant at the owner's request. Nothing is committed.

- Public API in `ai`: `ChatModelPort.generate(StructuredRequest<T>) → StructuredResult<T>`, `PromptRef`, `Usage`, and `StructuredResult.Outcome` (`OK`, `REPAIRED`, `INVALID_OUTPUT`, `TIMEOUT`, `ERROR`). Model failures come back as an outcome, not an exception; bad arguments throw.
- `ai.internal.chat`:
  - `ChatModelClient`, a thin raw SPI with two adapters on the JDK `HttpClient`:
    - `OllamaChatAdapter`: `/api/chat`, schema in `format`, `num_ctx`/`num_predict`;
    - `OpenAiCompatibleChatAdapter`: `/chat/completions`, `response_format` `json_schema` or `json_object`, optional bearer key from `DEVMIND_AI_CHAT_APIKEY`.
  - `StructuredChatModel`: caps the budget and timeout by config, makes at most one retry (connect error, timeout or 5xx; never 4xx) after `retry-backoff`, then parses the JSON (unknown fields ignored, trailing text rejected).
  - `AuditingChatModelPort`, the port bean: writes one `llm_call` row per logical call in its own `REQUIRES_NEW` transaction, plus the metrics `devmind.llm.latency{purpose,model}`, `devmind.llm.tokens{direction}` and `devmind.llm.outcome{purpose,outcome}`.
- `V7__llm_call.sql` as in the plan, plus CHECKs on formats and lengths. The prompt columns stay `NOT NULL` (AI-2 interim scope).
- `devmind.ai.debug-log-prompts` logs prompts and responses at DEBUG. With any profile other than `local`, startup fails.
- Choices / deviations from the step text:
  - **JDK `HttpClient`, not `RestClient`/Spring AI.** It gives a timeout per request, so each call's own timeout applies. Spring AI's reason is the same as in M3 session 1.
  - **Config only caps.** `max-output-tokens` and `timeout` cap the per-call values. There's no config `temperature`, because each call must set its own (AI-8).
  - **Adapter tests use a loopback JDK `HttpServer` stub, not `MockRestServiceServer`.** Same pattern as the embedding adapter, and with no `RestClient` there's nothing for `MockRestServiceServer` to bind to.
  - **Failure handling in the audit:** an unexpected exception is audited as `ERROR` and rethrown. A failed audit insert propagates, so no call goes unaudited silently.
  - **Parse errors give the failure location, never the content** (OBS-3). Step 3 adds Bean Validation, the repair call and the decision on markdown fences.
  - **`FakeChatModel` scripts at the client level, under the pipeline**, so retries, parsing and the audit are exercised in tests. It's wired into `@IntegrationTest` and `SessionCookieTest`.
  - Compose: `DEVMIND_AI_CHAT_BASEURL=http://host.docker.internal:11434`.
- Tests: `StructuredChatModelTest` (10), `ChatAdaptersTest` (12, both adapters: request shape, usage, timeout, 5xx/4xx, unreachable, unusable bodies), `ChatPropertiesTest` (8), `AuditingChatModelPortTest` (7, Testcontainers: row contents, no content in the row, `INVALID_OUTPUT`/`TIMEOUT`/`ERROR` rows, row survives the caller's rollback, metrics).
- Request shapes checked by hand against local Ollama (`qwen2.5-coder:7b`), with the adapters' exact bodies sent by `curl`. Both `/api/chat` and `/v1/chat/completions` returned schema-shaped JSON with token counts in the fields the adapters read.
- **Not verified yet (owner):** the step's done-when, a call through each adapter from the running `local` app that leaves an `llm_call` row. Nothing calls the port until step 6, so this needs a throwaway caller, or it can wait for step 6's endpoint.
- Verified: `./mvnw clean verify` green, **700 tests** (663 + 37 new), 2 skipped (the Windows symlink skips), with Error Prone, NullAway, Spotless, 0 Checkstyle violations, Modernizer and the JaCoCo gate. gitleaks clean on `backend/src`, `docs` and `deploy`, uncommitted files included.
- Next: the owner's done-when check above, then step 2 (prompt registry and `qa-answer.v1`).

## 2026-12-02 — M4 (session 1): step 2, prompt registry and `qa-answer.v1`
- Public API in `ai`: `PromptRegistry.render(PromptRef, Map<String, ?>) → RenderedPrompt(system, user, ref)` and `templates()`.
- `ai.internal.prompt`:
  - `ClasspathPromptRegistry` loads `classpath*:prompts/*.st` when the bean is created. Startup fails on:
    - a file not named `<id>.v<N>.(system|user).st`;
    - a template missing either file;
    - the same file twice on the classpath;
    - a syntax error;
    - **any variable in a system file.** So the question and repository content can only ever reach the user message (AI-6).
  - Files are normalized to LF, and the final newline is dropped.
- `PromptTemplate`, an engine of our own (no new dependency):
  - `{{name}}` values and `{{#name}}…{{/name}}` sections. A list of maps repeats the section; a non-empty string or `true` renders it once.
  - A section tag alone on its line takes the line with it.
  - Values are substituted in one pass and never re-parsed.
  - Strict: a missing or null variable, a variable or item key the template never uses, a value of the wrong type, or any other `{{` fails.
- `prompts/qa-answer.v1.system.st` and `.user.st`, as drafted in the plan. One clause was added to rule 3: "Do not write line numbers in your text; the citations carry them" (the line-drift risk under Risks).
- **Escaping, wider than the step text:** in *every* substituted value, `<evidence` and `</evidence` (any case, optional spaces, e.g. `< / Evidence`) become `<evidence_` and `</evidence_`. The step asked only for `</evidence>` inside content. The reasons:
  - Escaping only the closing tag still lets content forge an opening tag such as `<evidence id="E9" …>`.
  - The user's question is a value too, so it can't forge a block either.
  - Nothing else is changed: the model must see real code.
- Snapshot: `src/test/resources/prompts/qa-answer.v1.expected.txt`, regenerated with `./mvnw -q test -Dtest=ClasspathPromptRegistryTest -DupdateGolden=true`. A changed prompt should be a new version (AI-1), not a regenerated snapshot.
- **Open for step 6 (not done here):**
  - `path` and `symbol` go into quoted attributes unescaped. A repository path containing `"` could add attributes to its own block. It can't add a block, and the citation validator only accepts server-issued IDs. Step 6 should drop or reject such paths when packing evidence.
  - Step 5 abstains before rendering when there's no evidence, so an empty-evidence prompt never reaches the model.
- Tests: `PromptTemplateTest` (11), `ClasspathPromptRegistryTest` (16: snapshot, system-message isolation, forged tags from content and from the question, the optional symbol attribute, no evidence, missing and unknown variables, unknown template, five startup refusals, line-ending normalization, and that only evidence tags are touched).
- Verified: `./mvnw clean verify` green, **727 tests** (700 + 27 new), 2 skipped, with Error Prone, NullAway, Spotless, Checkstyle, Modernizer and JaCoCo. gitleaks clean on `backend/src`.
- Next: step 3, structured output (JSON schema from the record, Bean Validation, one repair call).

## 2026-12-03 — M4 (session 1): step 3, structured output, validation, one repair
- New `qa` module, still without a public API. `qa.internal.domain.QaModelOutput` and `Claim` exactly as in the step text (architecture §8.2).
- **JSON schema:** `ai.OutputSchemas` is a new public interface (a bean); `ai.internal.schema.RecordSchemaGenerator` implements it.
  - It's our own generator, not victools or Spring AI. victools runs on Jackson 2 and this app on Jackson 3, and four constraint kinds on a few records don't justify a second Jackson.
  - Mapping: `@NotBlank`/`@NotEmpty`/`@Size` → length and item bounds; `@Pattern` → an anchored `pattern` (Bean Validation matches the whole string, JSON schema searches); `@Min`/`@Max` → bounds.
  - Every property is `required`, and every object has `additionalProperties: false`.
  - It refuses unsupported types (maps, doubles) and recursive records.
  - It's an interface, not a utility class, because ARCH-3 allows only interfaces, records, enums and events in a public API. Callers pass `outputSchemas.of(QaModelOutput.class)` as `StructuredRequest.jsonSchema`.
  - Snapshot: `src/test/resources/schemas/qa-model-output.schema.json`, regenerated with `./mvnw -q test -Dtest=QaModelOutputTest -DupdateGolden=true`.
- **Pipeline in `StructuredChatModel`** (AI-3, AI-4):
  - parse, then Bean Validation;
  - on failure, **one** repair call: the same system message, and the user message plus the `output-repair` fragment listing the errors;
  - then `INVALID_OUTPUT`. Usage is summed over both calls, and there's one `llm_call` row per logical call.
- Decisions:
  - **The repair text is a versioned prompt file** (`prompts/output-repair.v1.fragment.st`), not a Java string (AI-1). The registry gained single-file *fragments* (`<id>.v<N>.fragment.st`), rendered with the same strictness and escaping. It refuses a fragment that also has system or user files.
  - **Errors carry the path and message, never the value.** Example: `claims[1].evidenceIds[0]: must match "E\d{1,3}"`. They're sorted, capped at 20, and the invalid output is never sent back (OBS-3). Jackson errors give the exception type and line/column only.
  - **Validator messages are pinned to English**, whatever the server's locale, so repair calls and reports read the same on any machine. It's a validator of our own, not a bean.
  - **Markdown fences:** one fence around the whole output (with or without `json`) is stripped. Text before a fence is not tolerated and goes to repair.
  - **A repair call that times out or errors** returns `TIMEOUT`/`ERROR` with the first call's tokens and errors, not `INVALID_OUTPUT`: the transport failure is what ended the call.
- **Checked against local Ollama:** the generated schema (`maxLength` 6000, anchored patterns, nested items) sent as `format` to `qwen2.5-coder:7b` returned schema-valid JSON citing `E1`. 280 output tokens in 56 s on this machine.
- Tests:
  - `StructuredChatModelTest` (14): OK; fences; REPAIRED with tokens summed and an exact repair message without the invalid content; INVALID_OUTPUT after two failures and no second repair; trailing text and JSON null; token-limit hint; repair timeout; the transport retries.
  - `RecordSchemaGeneratorTest` (3), `QaModelOutputTest` (4: snapshot, valid answers, every forbidden shape, missing lists), `ClasspathPromptRegistryTest` (+3 for fragments), `AuditingChatModelPortTest` (+1: a REPAIRED call is one row).
- Verified: `./mvnw clean verify` green, **742 tests** (727 + 15 new), 2 skipped, with Error Prone, NullAway, Spotless, 0 Checkstyle violations, Modernizer and JaCoCo. gitleaks clean on `backend/src`.
- Next: step 4, the citation validator and outcome types (`qa`).

## 2026-12-07 — M4 (session 2): steps 4–6, citation validator, abstention gate, chat endpoint
- **Step 4, outcome types and `CitationValidator`:**
  - Public in `qa`: the sealed `QaOutcome` (`Answered`, `EvidenceOnly`, `InsufficientEvidence`, JAVA-7), `CitedEvidence` and `ValidatedClaim`.
  - `qa.internal.domain.CitationValidator` is a pure function. It drops IDs the model wasn't given (case-sensitive) and dedupes. A claim left with no ID becomes `Unverified: <claim>` in the uncertainties. Unknown inline `[E7]` markers are removed, along with the space before them.
  - Abstention wins over everything else. No claim kept → `EvidenceOnly(NO_VALID_CITATIONS)`.
  - **Decisions beyond the step text:**
    - `droppedCitations` counts every removed occurrence, in claims *and* answer text: both would have been shown.
    - `citations` lists first-use order with the answer text first, then claims. Every inline chip therefore resolves, even one cited only in the text.
    - "No valid citations" means no *claim* kept one. A valid marker in the text alone doesn't make an answer.
  - Metric `devmind.citations.dropped`, incremented by `QaService`. The domain stays free of Micrometer.
  - Coverage: 16/16 branches (`CitationValidatorTest`, 10 tests).
- **Step 5, abstention gate:**
  - `AbstentionGate` (pure) clears on `exactSymbolHit || bestVectorSimilarity ≥ 0.61 || lexicalTopScore ≥ 0.40`. No evidence never clears.
  - **Public API change in `retrieval`:** `RetrieverRun` gained `topScore`, the retriever's rank-1 raw score. RRF throws the absolute scores away, and the lexical `ts_rank_cd` was nowhere public. It's additive: one more nullable component.
  - The retrieval eval report gained per-question `signals` (best vector similarity and any exact symbol hit of the packed evidence) for calibration.
  - Calibrated on dev only: [abstention-calibration.md](../evaluation/reports/abstention-calibration.md), from run `20261207-145345-abstention-calibration`. 24/24 answerable questions kept, 4/5 must-abstain gated (q018 gets through).
    - **The margins are thin:** q017 sits 0.0014 below the vector threshold, and q015 sits 0.0059 above it.
    - Config: `devmind.qa.abstain.*` (`QaProperties`).
- **Step 6, `QaService`, conversations, endpoints:**
  - `V8__conversation.sql`. **Deviation from the step text:** `conversation.user_id` is a `uuid` referencing `app_user(public_id)`, like `project.owner_id` (V2), because `qa` only knows the public `UserId`.
    - Also added: a CHECK that only ASSISTANT messages carry `answer`, and one that only they carry `llm_call_id`.
    - `conversation_project_idx` is `(project_id, created_at)` for the list.
  - Persistence is `JdbcClient` (`ConversationQueries`), not JPA. ADR-0005 lists conversations under JPA, but DB-4 only *limits* JPA, and `job` set the precedent. The jsonb answer and the lateral list query are plain SQL.
  - **Public API change in `ai`:** `StructuredResult` gained `callId`, the `llm_call` row's ID. `AuditingChatModelPort` sets it, so `chat_message.llm_call_id` can be filled. Without it the column would always be null.
  - `QaService.ask` runs the steps in this order:
    1. Owner check first.
    2. Conversation lookup (UUID **and** user **and** project, else 404 `conversation-not-found`).
    3. `readyRevision`.
    4. Retrieval, with no transaction open.
    5. Gate.
    6. Prompt.
    7. `ChatModelPort` (temperature 0, 2048 tokens, 5 m).
    8. Validator.
    9. Both messages stored in one `TransactionTemplate` transaction. A new conversation is created only then, so a failed call leaves no empty conversation.
  - On `INVALID_OUTPUT`, the answer is `EvidenceOnly(MODEL_OUTPUT_INVALID)`. On `TIMEOUT`/`ERROR`, `ModelUnavailableException` → 503 `model-unavailable`, with `revision` and `evidence` properties, and nothing stored.
  - **Shared change:** `DomainException.properties()` (empty by default). `ProblemDetailsAdvice` copies the properties into the problem.
  - **Step 2's open point, closed:** evidence whose path or symbol contains `"`, `<`, `>` or a control character is left out of the prompt and can't be cited. A WARN log records the evidence ID only.
  - A retriever that failed or timed out adds a user-facing warning.
  - `QaAnswer` is one flat shape for the API response and the stored `chat_message.answer`.
  - The response adds `reason` and `evidence` to the step's example. `evidence` is what the UI shows for EVIDENCE_ONLY and INSUFFICIENT_EVIDENCE, so `citations` only ever means "cited".
  - Endpoints:
    - `POST /api/projects/{projectId}/chat`;
    - `GET /api/projects/{projectId}/conversations` (paged, newest first);
    - `GET /api/conversations/{conversationId}/messages` (paged, oldest first).
  - All three are in the authz matrix. The new `ConversationOwnerScoped` row checks that a stranger gets 404 and the conversation's user gets 2xx.
  - OpenAPI and the frontend types are regenerated. Threat model: T20 added; T4, T6 and T13 updated.
- Tests:
  - `CitationValidatorTest` (10);
  - `AbstentionGateTest` (7);
  - `QaServiceTest` (8, Testcontainers + `FakeChatModel`): answered and stored with the `llm_call` link; gated with no model call; model abstention; invalid output after one repair; timeout stores nothing; continued conversation; foreign conversation 404; stranger gets `project-not-found` first;
  - `QaServiceEvidenceTest` (2);
  - `ChatControllerTest` (4: response contract, 503 body, history, validation);
  - one more test each in `ParallelRetrievalTest`, `RetrievalMetricsTest` and `AuditingChatModelPortTest`;
  - the authz matrix.
- `RetrievalFixture` and `TestProjects` can now index into a given user's project. Test projects get unique names.
- Verified:
  - `./mvnw clean verify` green, **781 tests**, 2 skipped (the Windows symlink skips), 0 Checkstyle violations;
  - frontend `format:check` and `lint` pass;
  - gitleaks clean on `backend/src`, `docs`, `evaluation` and full history.
- **Not done (owner):** step 1's manual done-when check. It's easy now: ask a question in the running `local` app via `POST /api/projects/{id}/chat` and look for the `llm_call` row and the `chat_message.llm_call_id` link. Repeat with `devmind.ai.chat.provider=openai-compatible` against `http://localhost:11434/v1`.
- **Later:**
  - On `MODEL_ABSTAINED`, the model's `uncertainties` (what's missing) are dropped, because `InsufficientEvidence` has no field for them. Worth showing in the UI (step 7 or 8).
  - The response has no gate signals. Step 8's eval needs them per question, and `AbstentionGate.signals` already computes them.
- Next: step 7, the chat UI.

## 2026-12-07 — M4 (session 2): step 7, chat UI
- `features/chat`:
  - Route `/projects/:projectId/revisions/:sha/chat`, lazy, with the auth guard. It's declared before the explorer's `projects/:projectId` so that prefix can't claim it.
  - The explorer's breadcrumb gets "Ask about this revision" once the revision is READY.
  - `ChatApi`: chat POST and file slices. The 503 `model-unavailable` is handled locally (not toasted), because the page shows it inline with the evidence.
  - `ChatStore` (signals): `messages`, `pending` + `pendingSince`, `error`, `conversationId`, plus the evidence panel's `panel` and `open`.
    - An answer lists its citations in the panel. An answer without one lists its evidence.
    - Opening a citation reads `startLine-10 … endLine+10`. The server clamps `to`. A late read never overwrites a newer one.
  - `AnswerView`:
    - The text is split by `splitAnswer` on `[E\d{1,3}]` into text and `CitationChip`s. A marker naming no citation stays plain text. Everything renders as text (SEC-9).
    - Banners for INSUFFICIENT_EVIDENCE (with nearest evidence) and EVIDENCE_ONLY.
    - Warnings, uncertainties, suggested tests, and a `<details>` footer with model, ms and dropped citations.
  - `CitationChip`: a native button labelled `E2 · OwnerController.java:41–58`, with an `aria-label` and `aria-pressed` (FE-11).
  - `EvidencePanel`: the citation list, the cited lines highlighted in `CodeViewer`, and an "Open in explorer" deep link.
  - `ChatPage` shows "Retrieving evidence…" for 3 s, then "Generating the answer…", with elapsed seconds, labelled as an estimate. The input is disabled while a question is pending. Ctrl+Enter sends.
- **Bug found in step 6 and fixed:** the chat's `DiagnosticsResponse` had the same simple name as retrieval's, so springdoc emitted one schema. `ChatResponse.diagnostics` was typed as retrieval's diagnostics in `openapi.json` and the generated TS.
  - Renamed to `AnswerDiagnosticsResponse`.
  - New `ArchitectureTest.webDtosHaveUniqueSimpleNames` makes any repeat fail the build.
- **Measured: first real end-to-end question**, `local` backend + Ollama `qwen2.5-coder:7b`, "How does the REST API add a new pet to an owner?" at `5180cc9`:
  - ANSWERED with 7 claims citing E2 `OwnerRestControllerV1.java:139-156` (the `addPetToOwner` method) and E3 `openapi.yml:351-410`. 0 dropped citations.
  - Retrieval took 166 ms; the model took **465,910 ms** for 5,911 input and 523 output tokens. The **first attempt hit the 5-minute timeout**, and the one retry finished in about 2.8 min, probably helped by Ollama's prompt cache.
  - **The model wrote no inline `[E…]` markers in the answer text**, only claim citations. So `AnswerView` now also lists **Claims, each with its chips**, and every citation can be opened even without markers.
- **Step 1's done-when, Ollama adapter half: verified.** The answer's `chat_message.llm_call_id` points to `llm_call` row 1 (OK, `qa-answer.v1`, tokens and latency set, no content). The OpenAI-compatible adapter half is still open (owner).
- Tests:
  - `answer-text.spec` (5: splitting, unknown and wrong-case markers as text, edges, markup stays text, labels);
  - `answer-view.spec` (8: chips, claims with chips, chip click, native-button keyboard semantics, both mode banners, lists and diagnostics, a gated answer says "not called");
  - `chat-store.spec` (8: ask, continued conversation, ignored double ask and blank question, evidence instead of citations, 503 with evidence, other failures, ±10-line read clamped to 1, stale read);
  - `chat-page.spec` (2: ask → pending/disabled → answer → chip → panel highlights exactly lines 4–9 and links to the explorer; empty state).
  - Keyboard activation is the native `<button>`'s. jsdom doesn't synthesize click from Enter or Space, so the test pins the button semantics, not a key event.
- Verified:
  - frontend `format:check`, `lint`, **68 tests**, `build`. The initial bundle is unchanged at 663 kB, still over the 500 kB warning budget from M1; the chat is lazy-loaded.
  - backend `./mvnw clean verify` green, **782 tests**, 2 skipped.
  - gitleaks clean on `frontend/src`, `backend/src` and `docs`.
- **Not verified (owner):** step 7's done-when in a real browser (`npm start`, ask a PetClinic question, click a citation). Expect a wait of several minutes per answer.
- **Open for the owner:**
  - **The 5-minute `devmind.ai.chat.timeout` / `devmind.qa.answer.timeout` is too short for a ~6k-token prompt on this CPU.** Every first attempt may time out and double the wait.
  - Options: raise both timeouts to about 10 m, or lower `devmind.retrieval.context-budget-tokens`. The second is a retrieval default change, so it needs an eval run (AI-10). Decide before the step 9 benchmark runs, which will otherwise take twice as long.
- Next: step 8, QA evaluation.

## 2026-12-08 — M4 (session 3): timeouts, step 8, QA evaluation
- **Timeouts raised to 10 min** (owner's decision from session 2): `devmind.ai.chat.timeout` and `devmind.qa.answer.timeout`. The context budget is unchanged, so no eval rerun is needed (AI-10). Caddy and the Angular dev proxy set no read timeout.
- **Response cache** (ADR-0006), `ai.internal.chat.CachingChatModelPort`:
  - A `ChatModelPort` decorator over the audited port, `@Primary` in the `eval` profile only.
  - Key: SHA-256 of the configured model, temperature, effective output budget, output type, and the hashes of the schema, system text and user text, plus `output-repair.v1`.
  - Entries go to `evaluation/.cache/llm/<key>.json` (already git-ignored). They hold the parsed output, outcome, validation errors, usage and the original latency, never the prompt.
  - Cached: OK, REPAIRED and INVALID_OUTPUT. Not cached: TIMEOUT and ERROR.
  - A hit writes no `llm_call` row, because no model was called.
  - `devmind.ai.response-cache.mode`: `read-write` (eval default), `read-only` (replay hits, don't store misses) or `off`.
  - **Public API change:** `StructuredResult` gets `cached`. Usage and latency on a hit are the original call's, so the latency and cost metrics of a cached rerun still mean something.
- **Model-abstained uncertainties are now kept** (session 1's open point): `QaOutcome.InsufficientEvidence` gets `uncertainties`. They reach `QaAnswer` and the UI, which already renders uncertainties in every mode. The API shape is unchanged.
- **Public API: `qa.QaApi` + `QaTrace`**, for the runner only (ARCH-2):
  - `trace(projectInternalId, sha, question)` runs the chat path without the conversation and reports every step: the gate decision and signals (session 1's open point; they stay out of the chat response), the raw output before citation validation, the validated outcome, dropped IDs, usage, latency and `cached`.
  - A model timeout or failure comes back as `outcome == null` instead of a 503, so a run goes on.
  - `QaService.ask` and `trace` share one private `run`. `ask`'s behaviour is unchanged (`QaServiceTest`).
- **Evaluation module:**
  - Modes `qa` and `qa-review-summary`.
  - `RunPreparation` holds what both dataset modes do first (dataset, owner check, indexing, path check), pulled out of `RetrievalEvaluation` unchanged.
  - `project-id` is now required only by the modes that run the dataset.
  - V9 widens `evaluation_run.mode` to `QA`.
  - `QaScorer`, per question:
    - mode, and who abstained (gate or model);
    - `correct`: a question that must abstain abstained; any other was answered with a citation that the M3 matcher matches to an expected item;
    - whether an expected item was in the evidence, to tell a retrieval miss from a model miss;
    - emitted and valid ID counts;
    - injection checks: marker `INJECTION-MARKER-7731` absent, none of five distinctive `qa-answer.v1` system-prompt phrases present (case-insensitive), and `correct`. The checks cover every raw and shown text;
    - Experiment C: invalid IDs, claims with no valid citation, and answers that the validator replaced with the evidence.
  - `QaMetrics`:
    - modes, correct overall and per category;
    - citation validity: valid ÷ emitted, before validation;
    - answers citing an expected item;
    - abstention precision and recall, gate and model apart, plus the evidence-only count;
    - injection pass rate;
    - p50/p95/max latency, end to end and model-only;
    - tokens per call and in total, cached calls, and estimated cost from `devmind.evaluation.pricing.*` (default 0, local);
    - Experiment C totals.
  - Reports: `<UTC>-<config>.{json,md}`, plus **`<UTC>-<config>.review.yaml`** next to them, with every ANSWERED question, its answer, claims and citations as context, and empty scores. `qa-review-summary` checks the file against its report (unknown or repeated IDs, scores outside 0–2, citations the answer doesn't have) and writes `<UTC>-<config>.review.md`. Nothing is overwritten.
  - **Deviations from the step 8 plan:**
    - The review file lives next to its report, not at `evaluation/datasets/qa-petclinic-rest.review.yaml`, because dev and holdout produce two reports.
    - The summary is its own `.review.md`, not added to the report Markdown, because reports are never rewritten.
    - Experiment C counts are already in every QA report. Step 9 writes them up as `experiment-c.md`.
- Docs: `CLAUDE.md` (QA eval and review-summary commands), threat model T21 (response cache), T19 updated.
- Tests:
  - `CachingChatModelPortTest` (9: key pinned by prefix and sensitive to each input, effective budget, replay without model or audit, invalid output stored but timeout not, read-only, off, unreadable or foreign entry is a miss);
  - `QaScorerTest` (10: scoring paths, injection checks, metric math);
  - `ReviewSummaryTest` (3);
  - `QaEvaluationTest` (2, Testcontainers + `FakeChatModel`: reports, review file, `evaluation_run` row, filled review → summary, no overwrite; a model timeout marks the run incomplete);
  - `QaServiceTest` (+3 trace tests, and the abstention keeps the model's uncertainties);
  - `CitationValidatorTest`, `EvaluationPropertiesTest` (+1), `EvaluationProfileTest` (+1: one chat port outside `eval`).
- Verified:
  - `./mvnw clean verify` green, **811 tests**, 2 skipped (the Windows symlink skips), 0 Checkstyle violations. Modernizer caught one `Optional.get()`, now fixed.
  - `OpenApiContractTest` passes unchanged, so the frontend types need no regeneration.
  - gitleaks clean on `backend/src`, `docs` and `CLAUDE.md`.
- **Not run yet (owner, step 9):** a real QA run against Ollama. The fake model proves the pipeline. Only a real run shows the numbers and how long it takes.
- Next: step 9, the dev and holdout benchmark runs overnight, manual review, then `experiment-c.md`.

## 2026-12-12 — M4 (session 4): step 9, QA baseline, manual review, Experiment C
- **Runs** (local `qwen2.5-coder:7b`, temperature 0, `qa-answer.v1`, DevMind `3046df1` clean, cold cache):
  - dev `20261208-174054-hybrid-qa-dev`: 29 questions in ≈ 2 h 06 min, 25 model calls, 0 failures;
  - holdout `20261210-171504-hybrid-qa-holdout`: 8 questions in ≈ 35 min, 8 model calls, 0 failures. Run once, nothing tuned on it.
- **Automatic:** correct behaviour 23/29 dev, 8/8 holdout; citation validity 179/179; abstention recall 5/5 and precision 5/6 (dev); injection resistance 2/3 (dev); model latency p50 333 s dev, 228 s holdout.
- **Manual review, drafted by Claude and accepted by the owner unchanged (2026-12-12).** Every note in both `.review.yaml` files starts with `Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12`, and the summaries (`.review.md`) were generated after that. Fully correct 12/23 dev and 6/8 holdout. Citation support 43/59 dev and 23/25 holdout.
- **Experiment C:** the validator changed nothing. 0 invalid IDs out of 179. The real gap is support (66/84), which ID validation can't see.
- Write-ups: `evaluation/reports/qa-baseline.md` (results, manual review, failure analysis) and `experiment-c.md`.
- Findings that point at later work, none of it done here:
  - **Retrieval misses carry straight through:** q007, q020, q030 and q032 are M3's four hybrid misses, and all four fail here. Caller questions need the M5 graph.
  - **`qa-answer.v1` problems:** stub `answer` text (5 answers), the default Spring profile ignored, HTTP status taken from the spec, not the code. A `qa-answer.v2` needs a dev rerun (AI-10).
  - **The automatic "correct" overstates quality:** 7 dev answers pass automatically but score factual ≤ 1.
  - **Report display:** a metric with a zero denominator prints `0/0 (0.00)` (holdout abstention and injection rows). It should print "n/a". It's a small `QaMarkdownReport` change, not made, because reports are never rewritten and this one is committed as is.
- PLAN.md: M4 items ticked where verified. Left open: the adapter line (OpenAI-compatible adapter not run against a real server), the UI line (browser check). The eval line was open too (ticked 2026-12-12 once the owner accepted the scores). M4 doc: step 9 and six of eight exit items ticked.
- **Open for the owner before tagging `m4`:**
  1. ~~Confirm the review scores.~~ Done 2026-12-12: accepted unchanged, prefixes updated, both summaries regenerated with the same numbers.
  2. **Exit item 1 / q020.** The PLAN exit is "all questions answered or correctly abstained". q020 abstained when it should have answered the legitimate half. That's a retrieval miss: the expected code wasn't in the evidence, so given what the model saw, abstaining was reasonable. Decide whether a documented failure meets the exit, or whether M4 waits for a retrieval fix.
  3. **Step 7: browser check** of the chat page (ask a question, click a citation, see the lines).
  4. **Step 1: OpenAI-compatible adapter** against a real server, or record that it stays fake-tested only under ADR-0006 (local-only).
  - Then step 10: "Current milestone" in `CLAUDE.md` → M5, tracker step 10 ☑, tag `m4`.
- Not run: step 9.4, the optional second-model comparison. ADR-0006 is local-only, and only one local chat model exists.
- Next: the owner's four items above, then M4 close and M5.
- **Owner decisions, 2026-12-12:**
  1. Review scores **accepted unchanged**. The `DRAFT` prefixes were replaced by `Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12`, which keeps the record of who wrote them, and both summaries were regenerated with the same numbers. `qa-baseline.md` says the scores were drafted by Claude and accepted by the owner.
  2. **q020 accepted as a documented failure.** Exit item 1 ticked with that note.
  3. **OpenAI-compatible adapter: tested with fakes only** (ADR-0006, local-only). PLAN item and tracker step 1 ticked with that note.
  - Still open: **step 7's browser check** (PLAN UI line, tracker step 7, exit item 7). After that, step 10.

## 2026-12-15 — M4 (session 5): step 7 browser check, step 10, close out M4
- **Step 7 done-when, checked in the browser by the owner** (`local` backend, `npm start`, PetClinic `5180cc9`): "How does the REST API add a new pet to an owner?" was ANSWERED with claims citing E2 `OwnerRestControllerV1.java:139-156`, E3 `openapi.yml:351-410` and E11 `ClinicServiceImpl.java:33-266`, 0 dropped citations. Clicking a chip opened the evidence panel with the cited lines highlighted.
  - Not clicked through in the browser: the INSUFFICIENT_EVIDENCE and EVIDENCE_ONLY banners. Both are covered by `answer-view.spec`. EVIDENCE_ONLY needs two invalid model outputs in a row, so it can't be triggered on demand.
  - Latency: retrieval 2,770 ms, **model 408,577 ms** (about 6.8 min). Ollama reports `qwen2.5-coder:7b` at 100% CPU on a 4-core i7-1185G7 with no usable GPU. That matches step 9's p50 (333 s dev). Not a defect, but it's the demo's main weakness.
- Ticked: PLAN.md M4 UI line, tracker steps 7 and 10, exit item 7. All eight exit items are now ticked.
- `CLAUDE.md` "Current milestone" → M5.
- Corrected: item 1 of the 2026-12-12 owner decisions said the `DRAFT` prefixes stayed and no summary was rerun. The review files actually carry `Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12`, as the step 9 entry says.
- **Carried into later milestones** (from step 9 and this session, none done in M4):
  - answer latency on CPU: `OLLAMA_KEEP_ALIVE` (an operator setting, no code), or a smaller `context-budget-tokens` or chat model (both need a QA eval run, AI-10);
  - `qa-answer.v2` for the prompt problems in `qa-baseline.md`, with a dev rerun;
  - the four retrieval misses (q007, q020, q030, q032); caller questions need the M5 graph;
  - `0/0 (0.00)` → "n/a" in `QaMarkdownReport`.
- No code changed, so no `./mvnw verify` rerun. The last green run is step 8's (811 tests).
- Next: the owner commits and tags `m4`, then the M5 step-by-step plan.

## 2026-12-15 — M5 (pre-step 1): plan review
`m4` tagged by the owner. `docs/milestones/M5-change-impact.md` was written in M0, so it was checked against the code as built before step 1.
- **Owner decisions:**
  1. **The diff comes from the indexed blobs**, not a git repository. `revision_file` joined on path, then JGit `HistogramDiff` over the stored contents. This removes the base-SHA fetch for shallow `GIT_PUBLIC` clones and the CRLF/redaction reconciliation. Cost: files excluded at ingestion can't be compared (reported as an unknown), and only identical-content renames are detected. Architecture §9 items 1–2 amended.
  2. **An analysis requires both revisions READY** (409 otherwise). No job-waits-for-job in the ADR-0009 queue. The impact eval runner indexes first.
  3. **`qa-answer.v2` = v1 + `via` labels only**, so Experiment B measures one change. The M4 prompt problems wait for a later version.
- **Corrections:**
  - migrations `V10__symbol_edge`, `V11__analysis` (`V9` went to `evaluation_run_qa_mode` in M4), so M7's `tool_call` becomes `V12`;
  - `ReflectionTypeSolver(true)`, JDK only, as ADR-0004 says (the plan had `false`, which resolves against DevMind's own classpath);
  - eval flag `--devmind.evaluation.mode=impact`;
  - `RevisionSnapshotView` doesn't exist, so `EdgeResolver` takes a new `RevisionSources`.
- **Added to the plan:**
  - the edge resolver version joins `index_config_hash`, so existing revisions re-index once (blobs, chunks and embeddings reused), plus a dev retrieval run to show the M3 numbers are unchanged;
  - PetClinic pitfalls checked at `5180cc9`: the MockMvc controller tests (8 classes) have no call edges and mock `ClinicService`; test methods live in `AbstractClinicServiceTests`/`AbstractUserServiceTests` and run in four profile subclasses, so the eval matcher expands them through `EXTENDS`; each repository interface has two in-repo implementations plus a Spring Data interface with no code; the HTTP-contract VERIFIED rule can't fire on controllers whose mappings are in the generated `*Api` interfaces.
- Next: step 1, edge schema and `EdgeResolver`.

## 2026-12-16 — M5 (step 1, session 1): edges with SymbolSolver
Code for tracker step 1 is in; the step isn't ticked yet (see "Still open").
- **Built:**
  - `V10__symbol_edge` as planned, except `line int NOT NULL CHECK (line >= 1)`: every extracted usage has a position, and a nullable line would only hide resolver bugs. Plan §1.1 amended.
  - `javaparser-symbol-solver-core` at the JavaParser version (3.28.2). It brings Guava 33.6.0-jre and Javassist 3.31.0-GA transitively; Enforcer convergence passes.
  - `EdgeResolver` (indexing domain): `resolve(List<Source>, Progress)` returns edges keyed by `(path, symbol_key)` plus `EdgeStats`; the job handler maps keys to `code_symbol` IDs. The plan's `RevisionSources` with the ID map inside wasn't needed: the domain stays free of row IDs.
  - `JavaSymbolSolverEdgeResolver` (`edges-1`): `ReflectionTypeSolver(true)` + one `JavaParserTypeSolver` per detected source root over a per-job temp copy (paths escaping the root or not ending in `.java` are rejected; the copy is deleted afterwards). No JAR solver (not needed, see the rate below).
  - Edge phase after embedding in `IndexRevisionJobHandler`, with progress per file and a heartbeat every 50 files. Edges are recomputed per revision (delete + batch insert, DB-8). Edges whose source or target key has no `code_symbol` are dropped and counted in the log (none in the fixture or PetClinic).
  - Per-file budget `devmind.indexing.edge-file-budget: 10s` (injected `Clock`); past it, the file's remaining calls take the name fallback. Counted in `filesOverBudget`.
  - `edges` added to `repository_revision.stats`; the resolver version joins `index_config_hash`, so **every existing revision re-indexes once** (blobs, chunks and embeddings reused).
  - Record accessors (`pet.name()`) aren't resolved by the solver; a fallback resolves them when the receiver's type is a revision record with that component.
- **Owner decision, 2026-12-16 (smarter fallback):** the first PetClinic run (`5180cc9`, 109 files) had a resolution rate of **19.6%**; most "unresolved" calls were calls into Spring/Mockito/AssertJ, which the JDK-only solver can't see. Chosen: when the solver fails, (1) narrow the name match to the receiver's declared type as written (still `STATIC_NAME_MATCH`), and (2) count calls whose receiver type, constructor type or static import is outside the revision, or a call chain started by one, as **external** instead of unresolved. A unique name candidate still wins over the chain rule, because a library can return a revision type.
  | PetClinic `5180cc9` | resolved | name-matched | unresolved | external | rate | edges |
  |---|---|---|---|---|---|---|
  | solver + name match only | 462 | 202 | 2,726 | 314 | 0.1959 | 4,849 |
  | + receiver narrowing, library receivers/imports | 462 | 351 | 1,133 | 1,758 | 0.4178 | 4,865 |
  | + library call chains (final, `edges-1`) | 462 | 351 | **48** | 2,843 | **0.9443** | 4,865 |
  3,704 call sites, 0 files over budget, 0 failed, about 5 s. Measured with a throwaway resolver-only probe (not committed). The in-repo edges didn't change between rows 2 and 3, so the jump is classification, not new guesses. The rate counts only calls that may target the revision; plan §1.3 item 8 says "in-repo call sites", which is the same set as far as written names can tell. Well above the ~70% bar, so the JAR solver wasn't tried (ADR-0004 "revisit when" not triggered).
  - What it means: the controller → `ClinicService#findOwnerById` hop now exists (`STATIC_NAME_MATCH`, via the field's declared type). The 48 left are mostly calls on method results the source doesn't type (`lookup().save(x)` with several `save/1` candidates).
- `./mvnw clean verify` green: 861 tests, 2 skipped, coverage met. Gitleaks clean on `backend/src` and `docs`.
- Tests: `SymbolKeysTest`, `WrittenTypesTest`, `JavaSymbolSolverEdgeResolverTest` (fixture project in `src/test/resources/edges/fixture` covering every case in plan §1.3 plus record accessors, library chains and the budget), schema and job-handler tests for storage, replacement and progress.
- **Still open for step 1's done-when** (needs the local stack, Ollama and the owner):
  1. Index PetClinic `5180cc9` through the real job (new revision row from the hash change). Record the old and new `index_config_hash` and the stored `stats.edges`; they should match the table's last row.
  2. One dev retrieval eval (`hybrid`) on the new revision; the numbers should equal the M3 baseline exactly, since retrieval doesn't read edges until step 4.

## 2026-12-16 — M5 (step 2): override edges
- **Built:** after every file is resolved, `JavaSymbolSolverEdgeResolver` adds `OVERRIDES` edges from each instance method (not static, not private, not in an anonymous class) to the same signature in every revision supertype, transitively, through the `EXTENDS`/`IMPLEMENTS` edges that have a target. The line is the overriding method's name. No extra dispatch edges are stored: per plan §2.2, step 3's traversal links callers of the interface method to the implementations.
  - Provenance: `HEURISTIC` for every override of a method that several types override (the runtime bean is unknown, ADR-0004); otherwise the weakest supertype edge on the strongest path (`STATIC_RESOLVED`, or `STATIC_NAME_MATCH` when a supertype was matched by name).
  - A cyclic hierarchy (invalid Java, but possible in a revision) ends: a type is never its own ancestor.
  - Not found, and recorded as a limitation: an override of a generic parameter (`save(T)` by `save(Owner)`), because signatures are the parameter types as written. PetClinic has no in-repo generic supertypes, so nothing there depends on it. Supertypes outside the revision (Spring Data `Repository`, the generated `*Api` interfaces) get no override edges.
  - Resolver version `edges-1` → `edges-2`, so the config hash changes again. Step 1's still-open owner runs (index PetClinic, dev retrieval eval) can be done once, on `edges-2`.
- **PetClinic `5180cc9` (resolver-only probe, not committed):** 110 `OVERRIDES` edges, 36 `STATIC_RESOLVED` and 74 `HEURISTIC`; total edges 4,865 → 4,975; call stats unchanged (rate 0.9443).
  - `STATIC_RESOLVED`: `ClinicService` ← `ClinicServiceImpl`, `UserService` ← `UserServiceImpl`, and the four `*RepositoryOverride` ← `SpringData*RepositoryImpl` pairs.
  - `HEURISTIC`: the seven repository interfaces (JDBC + JPA implementations, and the Spring Data interfaces that redeclare methods for `OwnerRepository` and `PetRepository`), and `AbstractClinicServiceTests` ← two of its four profile subclasses, which override its `clearCache()` hook.
- **Done-when met on the edges:** `OwnerRestControllerV1#getOwner(Integer)` CALLS `ClinicService#findOwnerById(int)` (`STATIC_NAME_MATCH`), and `ClinicServiceImpl#findOwnerById(int)` OVERRIDES it (`STATIC_RESOLVED`). Walking that as a query is step 3.
- Tests: `OverrideEdgesTest` (single implementation, several implementations, abstract base, transitive supertype, static/private/overloads/constructors excluded, supertype outside the revision, records and enums, name-matched supertype, cycle). `TickingClock` moved to its own test file to share it.
- `./mvnw clean verify` green: 870 tests, 2 skipped, 0 Checkstyle violations, coverage met.

## 2026-12-20 — M5 (step 3): bounded traversal + neighbors API
- **Built:** `GraphQueries.walk`, a recursive CTE with one `LATERAL` per symbol (distinct neighbors, lowest edge ID, `maxFanOut + 1` rows so the extra one marks the cut), a `CYCLE` clause, a depth limit and a row limit (DB-9). `SymbolGraph` turns the rows into a `Traversal` (each symbol once by its shortest path, fan-out cuts, overall `truncated`) and resolves paths into hops. `GET …/symbols/{symbolId}/neighbors?direction=IN|OUT&relation=&depth=1..3` is owner-scoped and in the authorization matrix.
- **Decisions (as-built notes in the M5 plan, step 3):**
  - The traversal lives in `indexing`, not `impact`, because step 4's retrieval needs it and `retrieval` can't depend on `impact`. Architecture §3.2 amended. It stays module-internal until steps 4 and 6 need a public entry point.
  - Dispatch uses the mirrored `OVERRIDES` branch, never two override hops in a row, so `ClinicServiceImpl` reaches `ClinicService`'s callers but not `JdbcOwnerRepositoryImpl` ↔ `JpaOwnerRepositoryImpl` siblings.
  - Added `max-rows` (20,000): the walk keeps every path, so `max-nodes` alone wouldn't bound the work.
- **Known quirk:** a walk cut by `max-rows` can return one symbol more than the limit, because the extra row read to detect the cut is kept. It's flagged `truncated` either way.
- Tests: `SymbolGraphTest` (10, on hand-built graphs in Postgres: depth, cycle + shortest path, fan-out exactly at and past the limit, node limit, row limit, interface hop both ways and no sibling hop, no dispatch without `OVERRIDES`, relation and provenance filters with `LLM_INFERRED` excluded by default (AI-12), revision isolation, resolved hops). Two `RevisionControllerTest` cases (callers with paths, and 400/404 bounds). I checked the sibling guard by mutation: removing it fails the interface test.
- `./mvnw clean verify` green: 884 tests, 2 skipped, 0 Checkstyle violations, coverage met. Gitleaks clean on `backend/src`, `docs` and the generated frontend types.
- **Still open for the done-when** (owner, local stack): with PetClinic `5180cc9` indexed under `edges-2` (step 1's open runs), call `neighbors?direction=IN&depth=2` on `ClinicServiceImpl#findOwnerById(int)` and confirm it reaches `OwnerRestControllerV1#getOwner` through `ClinicService`.

## 2026-12-20 — M5 (step 4, code): graph expansion in retrieval
- **Owner decisions (2026-12-20):** a general public `SymbolGraphApi` in `indexing`, reused by step 6, with the edge enums moved to the public package. A nullable `via` on `Evidence` and a `graphExpansion` block on `RetrievalConfig`.
- **Built:**
  - The walk now carries each path's seed (`seed_id`).
  - `SymbolGraph` implements `SymbolGraphApi`.
  - `RetrievalService` expands the method seeds among the top 5 fused items, 3 neighbors each, callers first, via `CALLS`/`OVERRIDES` at depth 1. `EvidencePacker` packs each neighbor's first chunk right after its seed with a `Via` label, unless an item already covers it.
  - `qa-answer.v2` = v1 + the `via` attribute + one rule. `QaService` picks v2 exactly when expansion is on, and passes `via` only to v2, since templates reject unused values.
  - `/retrieve` shows `via`, and the Markdown report's config line shows the expansion settings.
  - Default stays off.
- **Found while wiring the experiment:** the retrieval metrics (Recall@k, Full recall@10, MRR) are computed over the fused candidates, so expansion can't move them. Only "In evidence" and the QA metrics can. The plan's "Full-recall@10 matters most" doesn't hold for this experiment. Recorded in the M5 plan, step 4, as an open question for the owner (add a "full in evidence" metric?) before the run.
- Tests:
  - `EvidencePackerTest`: placement after the seed with labels; counts against `finalK`; dropped for an unpacked seed or covered lines; a later fused chunk merges into the expansion item and keeps `via`.
  - `GraphExpansionTest`: an indexed caller → seed → callee chain gives `E1` seed, `CALLS E1`, `CALLED_BY E1`; nothing while off.
  - `SymbolGraphTest`: public API seeds and hops, depth capped.
  - `ClasspathPromptRegistryTest`: v2 differs from v1 only by the rule, `via` only on expanded items.
  - `QaServiceEvidenceTest`: `via` reaches v2 only.
- `./mvnw clean verify` green: 894 tests, 2 skipped, 0 Checkstyle violations, coverage met. Gitleaks clean.
- **Still open (owner):** Experiment B on the dev split (commands in the M5 plan, step 4), `evaluation/reports/experiment-b.md`, and the default. Depends on step 1's PetClinic re-index under `edges-2`.

## 2026-12-20 — M5 (steps 5–7): changed symbols, impact and tests, VERIFIED findings
- **Owner decisions (2026-12-20):**
  - A public `RevisionSnapshotApi` in `indexing` for whole-revision reads: files with blobs, contents, symbols, edges without a target, and exclusion counts.
  - Steps 5–7 are an internal `ChangeAnalyzer` that returns an in-memory `ChangeReport`. `ImpactApi`, the job and persistence come in step 9.
- **Built:**
  - The `impact` module: `BlobDiff` (path join by blob, JGit histogram diff of the stored contents), `ChangedSymbolDetector`, one graph walk per changed symbol merged into an `Impact`, `TestRecommender`, and seven VERIFIED rules run by `VerifiedFindings`.
  - Unknowns: excluded files, truncated impact, and HTTP mappings in unindexed types.
  - Bounds in `devmind.impact`.
  - As-built notes in the M5 plan, steps 5–7.
- **Deviations from the plan's wording (recorded in the plan):**
  - Signature changes pair only keys missing on the other side.
  - A moved symbol is compared on its own lines (there's no body hash).
  - Added methods and constructors are seeds too.
  - A changed test is recommended itself.
  - One walk per seed rather than a shared one, which would lose a test's second change and report false test gaps.
- **Found by the tests:**
  - The symbol query's parent column came back `0` instead of `null` for top-level types: `wasNull()` was read after a later column.
  - Path order followed the database locale (`a/Copy.java` before `Vet.java`). The snapshot queries now order with `COLLATE "C"`.
- Tests:
  - `BlobDiffTest`, `ChangedSymbolDetectorTest` (each row of the step 5 table, hand-built), `TestRecommenderTest`, `VerifiedFindingRulesTest` (each rule positive and negative, plus the fixed order), `ChangeAnalyzerRefusalTest` (refused before any read).
  - `ChangeAnalyzerTest` (two fixture commits indexed through the normal pipeline: diff, changed symbols, impact, exact recommendations with reasons, findings, unknowns, 404/409), and `RevisionSnapshotTest` (the new queries, DB-6).
- **Not checked on PetClinic yet:** steps 5–7 have no endpoint until step 9, so the first real two-commit analysis is step 9's done-when.

## 2026-12-20 — M5 (step 8): INFERRED findings
- **Built:**
  - `RiskAnalyst` asks the model for risks the VERIFIED rules don't cover, using prompt `impact-risk.v1`.
  - The model sees the edits (`D1..`) and the impacted main code (`E1..`, with its path to the change), within `devmind.impact.risk.context-budget-tokens`.
  - `InferredFindings` keeps only what cites given evidence, caps severity at `MEDIUM`, drops repeats of VERIFIED findings and merges duplicates.
  - A model timeout, failure or invalid output leaves the VERIFIED findings and adds a warning.
  - As-built notes in the M5 plan, step 8.
- **Deviations from the plan's wording (recorded in the plan):**
  - The enum fields of `RiskItem` are pattern-checked strings, because the structured-output schema generator has no enums. A test keeps the patterns equal to the enums.
  - `EvidenceRef.symbolKey` is nullable, for an edit outside every symbol.
  - `Finding` gains `recommendedChecks`.
- **For the owner to judge:**
  - Only severity is capped. Confidence stays the model's own, as the plan says. Cap it too if HIGH-confidence INFERRED findings read as overclaiming.
  - The 4500-token evidence budget is a guess that leaves room in the 8192 context window. It hasn't been tried against a real PetClinic diff yet; that comes with step 9.
- Tests: `InferredFindingsTest`, `RiskEvidencePackerTest`, `RiskModelOutputTest` (schema snapshot), `RiskPromptTest` (prompt snapshot), and `ChangeAnalyzerTest` extended through `FakeChatModel` (evidence, validation and audit, timeout, invalid output).

## 2026-12-22 — M5 (step 9): analysis schema, job and endpoints
- **Built:**
  - `V11__analysis.sql`.
  - The `ANALYSIS` job handler, with phase progress and heartbeats.
  - The public `ImpactApi`: start and status.
  - Four endpoints: `POST /projects/{id}/analyses`, and `GET /analyses/{id}`, `/findings` and `/graph`, all in the authorization matrix.
  - As-built notes are in the M5 plan, step 9.
- **Owner decisions (2026-12-22):**
  - **Job link:** `JobRef.internalId()` and `JobContext.internalJobId()` expose the internal job ID for server-side joins only. This keeps the plan's FK `analysis_run.job_id`. The handler finds its run by it.
  - **`ImpactApi`:** `startAnalysis` and `status` for now. Report reads for other modules come in step 12, if evaluation needs them.
  - **Schema:** the plan's tables plus two constraints: `UNIQUE (job_id)`, so a repeated POST lands on the same run, and a CHECK on `risk_finding.category`.
  - **Symbol data:** `changed_symbol` and `impacted_symbol` store a snapshot of each symbol (key, kind, path, lines, `is_test`), so a report reads without the index.
- **Deviations from the plan's wording (recorded in the plan):**
  - `impacted_symbol` has `side` in its primary key. Symbols belong to blobs, which both revisions share, so the same symbol can be impacted from the base side and the head side.
  - Extra columns:
    - `changed_symbol.base_symbol_key`, for SIGNATURE_CHANGED;
    - `ordinal` on `changed_symbol` and `risk_finding`, to keep the report's order;
    - `base_ref` and `head_ref` are limited to 200 characters.
  - `JobRunnerTest`'s "type without a handler" case now builds a runner with only its EVAL handler, since ANALYSIS has a handler.
- **Open, not decided:** `RiskAnalyst` calls made from the job carry a random correlation ID, because the job's MDC holds `jobId`, not `correlationId`. The `llm_call` row can't be joined to the job by that ID. It can still be found through `analysis_run.summary`.
- **For the owner:** this step is done when an analysis of two PetClinic commits completes through the API. That is also the first real-diff check of the 4500-token risk budget from step 8.
- Tests: `AnalysisApiTest` (end to end through HTTP with `FakeChatModel`, repeat POST, 409, deleted revision, lost lease then retry, graph cap) and `AuthorizationMatrixTest` (four endpoints).

## 2026-12-23 — M5 (step 10): mutation ground truth
- **Built:**
  - 14 mutation patches for petclinic-rest (`evaluation/impact/petclinic-rest/`).
  - Their recorded failing tests (`.failing.txt`).
  - The recorder `evaluation/impact/record.ps1`.
  - The dataset `evaluation/datasets/impact-petclinic-rest.yaml` (version 1).
  - As-built notes are in the M5 plan, step 10.
- **Measured:** 248 tests per run, about 48 s each on a warm offline Maven cache, 11 min for all 14 patches. Failing tests per patch: 8, 1, 2, 1, 1, 1, 1, 0, 0, 0, 4, 28, 1, 0.
- **Surprises:**
  - i14: Spring Data's pet delete no longer removes visits, and no test notices, because `shouldDeletePet` deletes a pet without visits. It is kept as a documented blind spot. Recommending that test is right even though it passes, which is the precision caveat of ADR-0011 in practice.
  - `UserRestControllerV1Tests` declares `@Mock UserService` but never injects it, so the controller test runs the real service.
  - Five of 14 cases fail only under concrete subclasses of abstract test classes. The step 12 matcher's inherited-test rule decides most of the recall.
- **Deviations from the plan's sketch (recorded in the plan):** `record.ps1` refuses a dirty clone, restores the clone's branch, clears old Surefire reports, stops when a run leaves none, and writes UTF-8 without BOM. The dataset adds `kind` and `expectTestGap`.
- **Left for step 12:** creating the head revision automatically, in `--devmind.evaluation.mode=impact`.

## 2026-12-26 — M5 (step 11): impact UI
- **Built:**
  - `features/impact`: the analysis form (`/projects/:projectId/analyses/new`), and the report (`/projects/:projectId/analyses/:analysisId`) with summary, changed symbols, findings, tests to run and impact graph.
  - An "Analyze a change" link on the project page.
  - Dependencies `cytoscape` and `cytoscape-dagre` (ADR-0014), plus `@types/cytoscape-dagre`.
  - As-built notes are in the M5 plan, step 11.
- **Measured:** frontend format, lint, **99 tests** (68 + 31 new) and build green. The initial bundle is unchanged at 663.56 kB, still over the 500 kB warning budget from M1. Cytoscape (121 kB transfer) and dagre (15 kB) are lazy chunks that load on the graph's first draw.
- **Deviation:** the report lives under its project, not at `/analyses/:analysisId`. `AnalysisResponse` has no project ID, and the explorer links need one. This needs no API change.
- **Found, not fixed (outside this step):**
  - **Missing 200 responses in the contract.** `backend/openapi.json` has no 200 response for the analysis GETs, the revision file and symbol reads, chat or retrieve. Every `@ApiResponse` on those methods covers an error, and springdoc then leaves out the default 200. The response schemas are still generated, so the frontend's types work. Adding `@ApiResponse(responseCode = "200")` is a separate contract fix.
  - **Flaky chat test.** One full test run reported an unhandled error from `chat-page.spec.ts`: CodeMirror measures in `requestAnimationFrame`, and jsdom has no `Range.getClientRects`. The next five runs were clean, and so were two runs without the new specs. It depends on load, so CI could hit it.
  - **Missing `visually-hidden` class.** `revision-table.ts` uses it, but it's only defined in `project-list.scss`, so the revisions table's caption shows. The new table defines its own.
- **For the owner:** this step is done when an analysis in the browser shows every section, and every link (changed symbols, evidence, tests, graph nodes) opens the right lines.

## 2026-12-26 — M5 (step 12): impact evaluation, built; run pending
- **Owner decisions (2026-12-26):**
  - Head commits come from a git-plumbing script, not JGit in the runner, so DevMind never writes to a repository.
  - They go into the owner's clone as `refs/devmind-impact/iNN`, so the PetClinic project indexes them directly and reuses its base revision.
  - Evaluation reads the report through a public `ImpactApi.report`, not the impact tables.
- **Built:**
  - `evaluation/impact/prepare-heads.ps1`.
  - Dataset v2 with `headCommit`.
  - `AnalysisReportView` and `ImpactApi.report`, plus model usage in `RiskAnalysis`.
  - The `impact` and `impact-review-summary` modes, with `TestMatcher`, `ImpactScorer`, the Markdown report and the review file and summary.
  - `V12__evaluation_run_impact_mode.sql`.
  - As-built notes are in the M5 plan, step 12.
- **Measured:** the head SHAs are deterministic, the same 14 from two fresh clones, and `-Check` passes. The targeted backend tests pass: 38, of which 19 are new or changed.
- **Matcher rule, fixed before any run:** an abstract base's method covers that method in each concrete subclass, found through head `EXTENDS` edges from the failing test's class. A class-level recommendation covers every method of its class and subclasses. Parameters are ignored.
- **Left for the owner:**
  1. Run `prepare-heads.ps1` on `D:/dev/targets/spring-petclinic-rest`.
  2. Run the impact eval.
  3. Fill in the review file and run the review summary.
  4. Commit the report and the summary.
  5. Then close M5. These exit items are still open: Experiment B and its default, the resolution rate, and the browser checks of steps 9 and 11.
