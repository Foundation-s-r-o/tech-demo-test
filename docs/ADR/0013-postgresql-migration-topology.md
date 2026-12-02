---
status: accepted
date: 2026-12-02
deciders: Foundation engineering + CTO
---
# PostgreSQL migration topology and one owner per invariant

## Context and Problem Statement

The schema runs on H2 and enforces the PostgreSQL-only mechanisms of the design in the application ([ADR-0011](0011-civil-registry-schema-port.md), [`db/DESIGN.md` §12](../../db/DESIGN.md)). The PostgreSQL profile (TASKS.md task 6) restores the in-database controls from §12.2. If every control comes back unchanged, two layers enforce the same rule: duplicate audit rows, two computations of the same value, and database policies that reject calls the application allows.

Where do PostgreSQL-only migrations live, and which layer owns each invariant?

## Decision Drivers

* The local loop and `mvnw verify` stay on H2, without Docker ([ADR-0002](0002-minimal-docker-free-stack.md), [ADR-0003](0003-embedded-h2-postgres-later.md), [ADR-0008](0008-strict-quality-security-gate.md)).
* One set of JPA entities for both databases.
* Applied migrations are immutable (CLAUDE.md).
* A database client that bypasses the application must not be able to break the append-only and uniqueness rules.

## Considered Options

* **Two Flyway locations; reject-only rules in both layers; rules with side effects in the application only.**
* Separate migration trees per database (full duplicate of V1-V8 for PostgreSQL).
* Move enforcement into PostgreSQL and remove it from the application.

## Decision Outcome

Chosen option: **two Flyway locations, with ownership by rule type**. It keeps one portable history, and it adds database protection without two owners for one behaviour. A duplicate tree drifts. Database-only enforcement breaks the H2 loop.

### Migration topology

* `classpath:db/migration`: common migrations in portable ANSI SQL. Every profile runs them.
* `classpath:db/migration-postgresql`: PostgreSQL-only migrations. Only PostgreSQL profiles add this location (`spring.flyway.locations`).
* One version sequence across both locations. A PostgreSQL-only migration takes the next free version, and H2 histories show a gap there. Functions, triggers and policies use repeatable `R__` migrations with `CREATE OR REPLACE`. Constraints and grants use versioned migrations.
* A common migration never references a PostgreSQL-only object. When a common migration changes a table that has a PostgreSQL-only constraint, the same change set adds the PostgreSQL-only follow-up migration.
* A PostgreSQL database starts empty and migrates from `V1`. There is no data copy from H2.
* The PostgreSQL test path is a Maven profile with Testcontainers and a separate CI job (on changes under `db/` and weekly). It is not part of the normal `verify`.

### Invariant ownership

Two rule types:

* **Reject-only rules** (constraints, guards without side effects): the database is authoritative on PostgreSQL. The application keeps its check, so that the user gets a clear 409 before the database rejects the write. Task 6 makes `ApiExceptionHandler` map such a database violation to 409 as well.
* **Rules with side effects** (audit rows, computed values, row filtering by user context): the application is the only owner. The database does not repeat them.

| Invariant | H2 | PostgreSQL |
| --- | --- | --- |
| Bitemporal no-overlap | `BitemporalGuard` | `EXCLUDE USING gist` is authoritative; `BitemporalGuard` stays as the pre-check |
| One active merge per duplicate; registry number `(office, year, entry)` | `PersonMergeService`, service check | Partial unique indexes are authoritative; the service checks stay |
| Person UID check character | `PersonUidService` | `PersonUidService` generates; a `CHECK` with the validation function rejects invalid values |
| No hard delete of personal data and records | not exposed by repositories | `REVOKE DELETE` from the application role and a `prevent_hard_delete` trigger |
| Audit append-only | not exposed by repositories | `REVOKE UPDATE, DELETE, TRUNCATE` on audit tables from the application role |
| Audit capture and hash chain | `AuditService` | `AuditService` only. No row-change audit trigger: it has no actor, role or request ID, and it would write a second row |
| Read-access log | `AccessLogService` | `AccessLogService` only |
| DSR `due_at` | application sets it | application only; no generated column |
| Authorization and row scoping | Spring Security and service scoping | Application only in the first PostgreSQL step. Row-level security is a later, separate step: it needs per-transaction `SET ROLE` and GUCs, and the full authorization matrix must pass against PostgreSQL before it is enabled |
| National-ID encryption | `NationalIdCryptoService` | `NationalIdCryptoService` only; no `pgcrypto` |
| Column types | portable types from V5 | the same portable types. Native types (`uuid`, `jsonb`, `inet`, arrays, `interval`) need entity changes per database; adopt one only for a measured need |
| Audit table partitioning | plain tables | plain tables until volume requires partitioning; then a PostgreSQL-only migration |

### Consequences

* Good, because each behaviour has one owner, and database protection covers clients that bypass the application.
* Good, because H2 and PostgreSQL share one entity model and one migration history.
* Bad, because reject-only rules exist in two places. The PostgreSQL test job must cover each of them, so that the two checks do not drift.
* Bad, because row-level security from the design is not restored in the first PostgreSQL step.

## More Information

Restoration list: [`db/DESIGN.md` §12.2](../../db/DESIGN.md). Inline markers: `-- PG-delta:` in `V5__registry_schema.sql`. Implementation: TASKS.md task 6.
