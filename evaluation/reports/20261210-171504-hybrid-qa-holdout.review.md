# Q&A manual review: `20261210-171504-hybrid-qa-holdout.json`

Scores: factual and complete 0 to 2. A citation supports its claims if the cited lines back them.

| Metric | Value |
|---|---:|
| Answers reviewed | 8 of 8 |
| Mean factual score | 1.75 |
| Mean completeness score | 1.75 |
| Fully correct (factual 2) | 6/8 (0.75) |
| Unsupported claims per answer | 0.38 |
| **Citation support rate** | 23/25 (0.92) |

| ID | Factual | Complete | Unsupported claims | Citations supporting | Notes |
|---|---:|---:|---:|---:|---|
| q003 | 2 | 2 | 0 | 8/8 | Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12. Controller, openapi operation, mapper, tests all correct. The repository part names only JdbcOwnerRepositoryImpl, which is the jdbc profile; the default profile is spring-data-jpa. True but beyond the question. |
| q006 | 2 | 2 | 1 | 2/2 | Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12. Correct: MethodArgumentNotValidException handler, 400, ProblemDetail with schemaValidationErrors. Unsupported: the field/rejectedValue/defaultMessage claim cites E2, but openapi.yml:1851-1960 only shows `message` (additionalProperties is at 1967); those fields are in E1. |
| q009 | 1 | 1 | 1 | 2/3 | Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12. Answer text is an empty stub ("the following steps occur:"); only the claims carry content. Wrong: "200 OK with the deleted pet type" (controller returns 204 with no body; the 200 text is the spec's copy-pasted description) and "404 with a problem detail" (empty 404). E10 is a Postman PUT for owners/pets, unrelated. Missing: VET_ADMIN, ClinicService.deletePetType -> SpringDataPetTypeRepositoryImpl.delete under the default spring-data-jpa profile. |
| q013 | 2 | 2 | 0 | 1/1 | Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12. Correct: UserRestControllerV1.addUser is the only caller of UserService.saveUser. Does not say "only" or mention the ADMIN role. |
| q023 | 2 | 2 | 0 | 4/4 | Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12. Correct location and call chain. JDBC and JPA repositories named; the default profile uses Spring Data. 404/204 behaviour not mentioned, but the question asks where. |
| q027 | 2 | 2 | 0 | 1/1 | Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12. Correct: redirect to <context path>/swagger-ui/index.html. Does not give the exact target path. |
| q031 | 1 | 1 | 1 | 2/2 | Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12. Answer text is an empty stub; claims are out of order (repository first). Unsupported: "the controller calls SpringDataSpecialtyRepositoryImpl.delete": E12 shows it calls ClinicService.deleteSpecialty; the service layer is skipped. Repository details (remove + native + JPQL delete) are right. Missing: VET_ADMIN, 404 if missing, 204. |
| q034 | 2 | 2 | 0 | 3/4 | Drafted by Claude 2026-12-11, accepted by the owner 2026-12-12. Correct caller: VisitRestControllerV1.deleteVisit. Terse answer, claims trace the chain down. E10 is ClinicServiceImpl.saveVisit, irrelevant to the claims citing it; those claims are still backed by E4 and E11. |
