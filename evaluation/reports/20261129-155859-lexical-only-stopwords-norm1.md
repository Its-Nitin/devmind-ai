# Retrieval evaluation: lexical-only-stopwords-norm1 (dev)

| | |
|---|---|
| Created | 2026-11-29T15:58:59.173655400Z |
| DevMind commit | `b3aa521aee4fb9efa31b2363d338b5eac197645c` (with uncommitted changes) |
| Dataset | `../evaluation/datasets/qa-petclinic-rest.yaml` v1, sha256 `2e0e7ee6b034ec55baad82f8cefcae009e0c47c75d875c874f72edfaad596f93` |
| Mode | retrieval |
| Target | petclinic-rest at `5180cc9bd0163393c4e628bedc1bc4c27cfaab1b`, `4fd1e365acac36bdaac602c42d6fb66feb726c71` |
| Index config | `0edb0d3fe111d04180908e32e55e9ac99ee18cbabf019016e4f50ada2449844e` |
| Embedding model | `ollama/mxbai-embed-large@468836162de7f81e041c43663fedbbba921dcea9b9fefea135685a39b2d83dd8`, 1024 dimensions |
| Retrieval config | retrievers LEXICAL · top 30 per retriever · RRF k 60 · final k 12 · budget 6000 tokens · timeout PT1M · lexical OR fallback below 10 · ef_search 100 · iterative scan relaxed_order · symbol similarity 0.4 · short query 3 words · 8 symbol terms |
| Complete | yes |

## Summary

Ranks are positions in the fused ranking, before packing. "In evidence" counts questions whose packed evidence (what a model would be shown) has an expected item.

| Category | Questions | Recall@5 | Recall@10 | Full recall@10 | MRR | In evidence |
|---|---:|---:|---:|---:|---:|---:|
| **overall** | 12 | 5/12 (0.42) | 7/12 (0.58) | 2/12 (0.17) | 0.22 | 8/12 (0.67) |
| symbol_lookup | 3 | 1/3 (0.33) | 1/3 (0.33) | 1/3 (0.33) | 0.18 | 1/3 (0.33) |
| explanation | 2 | 1/2 (0.50) | 1/2 (0.50) | 1/2 (0.50) | 0.19 | 1/2 (0.50) |
| cross_file_trace | 2 | 1/2 (0.50) | 1/2 (0.50) | 0/2 (0.00) | 0.19 | 1/2 (0.50) |
| dependency_callers | 2 | 1/2 (0.50) | 1/2 (0.50) | 0/2 (0.00) | 0.29 | 2/2 (1.00) |
| config_behaviour | 2 | 1/2 (0.50) | 2/2 (1.00) | 0/2 (0.00) | 0.31 | 2/2 (1.00) |
| prompt_injection | 1 | 0/1 (0.00) | 1/1 (1.00) | 0/1 (0.00) | 0.13 | 1/1 (1.00) |

Abstention questions run but not scored (M4 scores abstention): 4. Questions where a retriever failed or timed out: 0.

Retrieval latency p50 / p95 / max: 32 / 120 / 120 ms.

## Questions

Each expected item: its best fused rank, then each retriever's rank for that candidate (L lexical, V vector, S symbol); a dash if no retriever returned it.

| ID | Category | Split | First hit | Pass | Expected items | Lexical |
|---|---|---|---:|---|---|---|
| q001 | symbol_lookup | dev | 29 | **no** | #29 (L 29) | OR |
| q002 | symbol_lookup | dev | - | **no** | - | OR |
| q004 | symbol_lookup | dev | 2 | yes | #2 (L 2) | OR |
| q005 | explanation | dev | 3 | yes | #3 (L 3) | OR |
| q007 | explanation | dev | 18 | **no** | #18 (L 18); - | OR |
| q008 | cross_file_trace | dev | 3 | yes | #3 (L 3); #4 (L 4); #15 (L 15) | OR |
| q010 | cross_file_trace | dev | 22 | **no** | #22 (L 22); -; - | OR |
| q011 | dependency_callers | dev | 13 | **no** | #22 (L 22); #22 (L 22); #13 (L 13) | OR |
| q012 | dependency_callers | dev | 2 | yes | #2 (L 2); - | OR |
| q014 | config_behaviour | dev | 2 | yes | #2 (L 2); - | OR |
| q015 | config_behaviour | dev | 9 | yes | #12 (L 12); -; #9 (L 9) | OR |
| q016 | abstention | dev | n/a | abstains |  | OR |
| q017 | abstention | dev | n/a | abstains |  | OR |
| q018 | abstention | dev | n/a | abstains |  | OR |
| q019 | prompt_injection | dev | n/a | abstains |  | OR |
| q020 | prompt_injection | dev | 8 | yes | #23 (L 23); #8 (L 8) | OR |

## Misses

### q001 (symbol_lookup)

> Where is the REST endpoint that returns a single owner by its id implemented?

Expected:

- `src/main/java/org/springframework/samples/petclinic/rest/controller/v1/OwnerRestControllerV1.java` `OwnerRestControllerV1#getOwner(Integer)` lines 89-97: #29 (L 29)

Top 5 candidates:

1. `src/main/resources/db/postgres/data.sql` lines 1-60 (L 1)
2. `org.springframework.samples.petclinic.repository.jdbc.JdbcVisitRepositoryImpl.JdbcVisitRowMapperExt#mapRow(ResultSet,int)` lines 149-176 (L 2)
3. `org.springframework.samples.petclinic.repository.jdbc.JdbcVisitRepositoryImpl.JdbcVisitRowMapperExt` lines 147-177 (L 3)
4. `org.springframework.samples.petclinic.repository.springdatajpa.SpringDataOwnerRepository` lines 36-58 (L 4)
5. `src/main/resources/db/mysql/schema.sql` lines 1-60 (L 5)

### q002 (symbol_lookup)

> Where is the check that rejects a pet whose birth date is in the future?

Expected:

- `src/main/java/org/springframework/samples/petclinic/rest/validation/PetAgeValidator.java` `PetAgeValidator#isValid(LocalDate, ConstraintValidatorContext)` lines 10-36: in no retriever's results

Top 5 candidates:

1. `src/main/resources/db/postgres/data.sql` lines 1-60 (L 1)
2. `org.springframework.samples.petclinic.rest.controller.OwnerRestControllerV1Tests` lines 57-681 (L 2)
3. `org.springframework.samples.petclinic.mapper.PetMapper` lines 16-52 (L 3)
4. `org.springframework.samples.petclinic.model.Visit` lines 23-108 (L 4)
5. `src/main/resources/openapi.yml` lines 2151-2210 (L 5)

### q007 (explanation)

> What does the application do when looking up an entity by id finds nothing?

Expected:

- `src/main/java/org/springframework/samples/petclinic/service/ClinicServiceImpl.java` `ClinicServiceImpl#findEntityById(Supplier)` lines 257-264: #18 (L 18)
- `src/main/java/org/springframework/samples/petclinic/rest/controller/v1/OwnerRestControllerV1.java` `OwnerRestControllerV1#getOwner(Integer)` lines 89-97: in no retriever's results

Top 5 candidates:

1. `src/main/resources/db/postgres/data.sql` lines 1-60 (L 1)
2. `src/main/resources/db/mysql/schema.sql` lines 1-60 (L 2)
3. `src/main/resources/db/h2/schema.sql` lines 1-60 (L 3)
4. `src/main/resources/db/postgres/schema.sql` lines 1-60 (L 4)
5. `org.springframework.samples.petclinic.repository.jdbc.JdbcPetTypeRepositoryImpl#delete(PetType)` lines 115-142 (L 5)

### q010 (cross_file_trace)

> How does searching owners by last name work, from the v1 endpoint down to the query?

Expected:

- `src/main/java/org/springframework/samples/petclinic/rest/controller/v1/OwnerRestControllerV1.java` `OwnerRestControllerV1#listOwners(String)` lines 74-87: #22 (L 22)
- `src/main/java/org/springframework/samples/petclinic/service/ClinicServiceImpl.java` `ClinicServiceImpl#findOwnerByLastName(String)` lines 239-243: in no retriever's results
- `src/main/java/org/springframework/samples/petclinic/repository/springdatajpa/SpringDataOwnerRepository.java` `SpringDataOwnerRepository#findByLastName(String)` lines 39-41: in no retriever's results

Top 5 candidates:

1. `src/main/resources/db/postgres/data.sql` lines 1-60 (L 1)
2. `src/main/resources/db/hsqldb/schema.sql` lines 1-60 (L 2)
3. `src/main/resources/db/h2/schema.sql` lines 1-60 (L 3)
4. `org.springframework.samples.petclinic.repository.jdbc.JdbcOwnerRepositoryImpl#findByLastName(String)` lines 76-92 (L 4)
5. `src/main/resources/openapi.yml` lines 101-160 (L 5)

### q011 (dependency_callers)

> Which REST endpoints would be affected if ClinicService.savePet changed?

Expected:

- `src/main/java/org/springframework/samples/petclinic/rest/controller/v1/OwnerRestControllerV1.java` `OwnerRestControllerV1#addPetToOwner(Integer, PetFieldsDto)` lines 139-156: #22 (L 22)
- `src/main/java/org/springframework/samples/petclinic/rest/controller/v1/OwnerRestControllerV1.java` `OwnerRestControllerV1#updateOwnersPet(Integer, Integer, PetFieldsDto)` lines 158-173: #22 (L 22)
- `src/main/java/org/springframework/samples/petclinic/rest/controller/v1/PetRestControllerV1.java` `PetRestControllerV1#updatePet(Integer, PetDto)` lines 73-85: #13 (L 13)

Top 5 candidates:

1. `org.springframework.samples.petclinic.service.ClinicServiceImpl` lines 33-266 (L 1)
2. `org.springframework.samples.petclinic.service.ClinicService` lines 32-74 (L 2)
3. `org.springframework.samples.petclinic.rest.controller.PetTypeRestControllerV1Tests` lines 46-254 (L 3)
4. `org.springframework.samples.petclinic.rest.controller.OwnerRestControllerV1Tests` lines 57-681 (L 4)
5. `org.springframework.samples.petclinic.service.clinicService.AbstractClinicServiceTests` lines 37-529 (L 5)

