# Tasks

Implement in this order. Keep each item focused on the goal and desired outcome;
do not preserve historical notes here. Git is the history.

Task numbers are stable identifiers: completed tasks are removed without
renumbering the rest, and a new task always takes the next unused number.

New tasks are derived by applying the discovery rules at the bottom of this file
to `docs/ARCHITECTURE.md`, the ADRs, and `SECURITY.md`.

2. Add login throttling.
   - Goal: protect login against account and source-address brute-force attempts before the template is exposed beyond local/demo use.
   - Clarification: this is a `SECURITY.md` known residual gap. Keep the control compatible with the current session-login model and document only the intended behavior.
   - How: don't hand-roll counters. Listen for Spring Security's `AuthenticationFailureBadCredentialsEvent`/`AuthenticationSuccessEvent` and gate an `AuthenticationProvider`/`UserDetailsService` on a per-username+IP failure count backed by a Caffeine cache (swap to Redis only when clustered) with exponential backoff. Add Bucket4j (token-bucket) as a filter ahead of the auth entry point for per-source-address limiting, and record lockouts to `AUDIT.SECURITY_EVENT` via the existing `SecurityEventListener`.

3. Verify logging implementation.
   - Goal: understand how application logging works today and whether it matches the template goal.
   - Clarification: check backend logging configuration, security/audit logging, frontend console handling, and test expectations. Document only the intended behavior and required controls.
   - How: backend is SLF4J over Spring Boot's Logback (`logback-spring.xml`); set per-profile levels via `logging.level.*` and enable Boot 4 structured JSON logs for `prod` (`logging.structured.format.console=ecs`) with trace/span IDs via Micrometer MDC. Keep auth/audit events on `SecurityEventListener` -> `AUDIT.SECURITY_EVENT` (no passwords/PII). Frontend: strip `console.*` from prod builds (Terser `drop_console`) and enforce the ESLint `no-console` rule behind a small logger wrapper. Deliverable is a short "intended logging + never-log" note.

4. Verify observability endpoints in the test harness.
   - Goal: make the test/doctor output explicitly name the observability endpoints it verifies.
   - Clarification: this is a `SECURITY.md` known residual gap. Current supported surface should be Actuator health plus any authenticated operational endpoint that is intentionally exposed. Keep full OTel/Prometheus/Grafana/Loki out unless reintroduced as supported runtime.
   - How: source of truth is Spring Boot Actuator's `management.endpoints.web.exposure.include`. Add a test (Playwright `test_observability.spec.ts` or a MockMvc slice) asserting `GET /actuator/health` is public/UP and `/actuator/**` returns 401 anonymous / 200 for SUPERVISOR, and make `doctor` echo the endpoint list it verifies.


6. Add a PostgreSQL production profile.
   - Goal: provide a real production database path while preserving the fast embedded-H2 local loop.
   - Clarification: source comments currently mark this as deferred. This remains production-hardening work until the repo has a supported deployment target.
   - How: keep datasource + Hibernate dialect profile-driven (never hardcode a dialect). Add `application-prod.properties` with a PostgreSQL `DataSource` (HikariCP is the Boot default pool) and let Hibernate auto-detect the dialect. Follow [ADR-0013](docs/ADR/0013-postgresql-migration-topology.md): common migrations stay ANSI-portable in `db/migration`, PostgreSQL-only controls go to `db/migration-postgresql` with the owner the ADR assigns, and database violations of reject-only rules map to 409. Size the connection pool for one extra connection per personal-data read: the access-log entry commits in its own transaction (task 37). Test with a Testcontainers PostgreSQL Maven profile and a separate CI job, so the default local loop stays Docker-free.

7. Add MFA or stronger identity.
   - Goal: replace the demo-grade DB-backed login posture with production-grade account protection before real users rely on the service.
   - Clarification: source comments currently mark stronger identity as deferred. Keep feature code independent of a specific identity provider until the target is chosen.
   - Clarification: MFA gets one switch (for example `app.security.mfa.enabled`), off in `local`, `it` and `e2e` so login tests need no second factor, on by default and in `prod`; `prod` refuses to start with it off. Details: task 76.
   - How: use Spring Security 7's native MFA (`@EnableMultiFactorAuthentication`) — one-time tokens, WebAuthn/passkeys, and TOTP modelled as progressive authority granting; no external IdP required. Keep an OIDC boundary open (`spring-boot-starter-oauth2-client`) so Keycloak/OIDC can be added later for SSO/federation without touching feature code. Store TOTP secrets / WebAuthn credentials via the deployment secret manager, never in the repo.

8. Make the prod profile fail fast on incomplete configuration.
   - Goal: a `prod`-profile boot with missing/invalid required config must fail at startup
     with a clear message, never limp along with defaults.
   - Clarification: crypto keys already fail fast; extend the same discipline to all
     security-relevant config (allowed origins, session policy; task 38 covers the datasource) and document the
     complete required-env-var list in one place.
   - How: consolidate config into validated `@ConfigurationProperties` (JSR-303 +
     `@Validated`), add a boot test asserting `prod` fails without the required vars, and a
     generated/maintained "required environment" table in SECURITY.md.

9. Expose and verify readiness/liveness probes plus graceful shutdown.
   - Goal: give the app real operational lifecycle behavior (K8s-style probes, connection
     draining) ahead of any deployment target.
   - Clarification: extends task 4 — fold into it if done together.
   - How: `management.endpoint.health.probes.enabled=true`, `server.shutdown=graceful` with
     a timeout, and assert `/actuator/health/liveness|readiness` in the observability test.

10. Resolve the persisted-state parsing TODO.
    - Goal: make invalid `localStorage` values in `ui/src/common/persistService.ts` behave predictably.
    - Clarification: decide the intended user-visible and developer-visible outcome for malformed persisted JSON; avoid silent ambiguity.
    - How: wrap the `JSON.parse` in `persistService.ts` in try/catch; on a malformed value, drop the key (`localStorage.removeItem`) and fall back to the default rather than throwing. Validate the parsed shape with the existing Yup schema before use, and surface one diagnostic via the frontend logger wrapper.

11. Resolve the date-format configuration TODO.
    - Goal: make `ui/src/components/form/DatePicker.tsx` use the intended date-format policy.
    - Clarification: either keep the Slovak template default as an explicit product decision or connect it to supported application configuration.
    - How: decide the policy — keep Slovak `dd.MM.yyyy` as an explicit exported default constant, or source it from app config/i18n. Route `DatePicker.tsx` and every caller through one shared formatter helper built on the date library the UI already bundles, so there is a single format source of truth.

12. Codify the architecture rules as ArchUnit tests.
    - Goal: turn `docs/ARCHITECTURE.md` claims (feature packages over shared infrastructure,
      the dependency rules in `docs/ARCHITECTURE.md` "Dependency rules", constructor injection,
      no vendor dialect/SQL imports) into executable tests that fail `verify`.
    - Clarification: these rules are currently enforced only by review; ArchUnit makes the
      documentation self-verifying and catches drift from generated/refactored code.
    - How: one `ArchitectureTest` class with `com.tngtech.archunit` rules per documented
      constraint; run in the normal unit-test phase (no Docker, milliseconds).

13. Add invariant tests for app-layer-enforced database rules.
    - Goal: prove the rules that PostgreSQL would enforce natively (bitemporal non-overlap,
      append-only vital records, audit hash-chain continuity, no-delete) hold under adversarial
      inputs — the application layer is currently their only enforcement point.
    - Clarification: `BitemporalGuardTest`/`AuditServiceTest` cover happy paths; the PG-delta
      controls have no DB backstop on H2, so property-style tests are the real safety net.
    - How: jqwik property tests for BitemporalGuard interval logic and hash-chain
      verification under random interleavings; concurrency test for double-registration.
      Optionally run PIT mutation testing once, advisory-only, on these packages to check the
      tests actually kill faults — do not wire PIT into the gate.

14. Add a frontend unit-test layer for pure logic.
    - Goal: catch logic regressions (persist-state parsing, date formatting, Yup schemas,
      axios interceptors) in milliseconds instead of only via the slow E2E suite.
    - Clarification: the UI currently has zero unit tests — every regression must survive to a
      Playwright run to be caught. Keep scope to pure logic; component rendering stays with
      Storybook + smoke.
    - How: Vitest + Testing Library, `npm test` wired into `doctor` and CI beside lint. Start
      with the code touched by tasks 10 and 11 so those fixes land with tests.


16. Review accepted OpenAPI cuts.
    - Goal: decide which accepted cuts in the design reference `db/openapi.yaml` should remain intentional scope limits and which should become implemented API/UI behavior.
    - Clarification: cover dissolution amendments, DSR status governance and Art. 12 extension handling, audit-event paging, representative portal access, and codelist-backed office/municipality inputs.
    - How: triage each documented cut in `db/openapi.yaml` as "intentional scope limit" (leave, note it) or "to implement". For the latter, implement the controller, refresh `ui/api-docs.json`, regenerate the client (`npm run generate-openapi-services`), implement the UI, and cover with Playwright. Cross-check against items 17-18 so contract, client, and tests move together.

17. Ensure the UI uses the published API surface and tests cover those features.
    - Goal: close the gap between the published OpenAPI contract, generated UI client, implemented UI features, and Playwright coverage.
    - Clarification: the contract is the springdoc output, committed as `ui/api-docs.json` ([ADR-0006](docs/ADR/0006-rest-openapi-generated-client.md)); `ui/src/api/generated/` is derived from it. `db/openapi.yaml` is a design reference only. Cover missing API-backed user workflows, not every low-level endpoint mechanically.
    - How: regenerate the typed client from the contract with `npm run generate-openapi-services` (openapi-generator, typescript-axios) and route all UI calls through it (no hand-rolled axios). Map each `x-required-roles` workflow from the design reference to a Playwright spec; `test_openapi.spec.ts` already gates live-spec-vs-committed drift.

18. Ensure every role has at least two Playwright tests.
    - Goal: prove the six demo roles have meaningful positive and negative coverage.
    - Clarification: this is a `SECURITY.md` known residual gap. Current roles are `SUPERVISOR`, `CLERK`, `DPO_OFFICER`, `SECURITY_AUDITOR`, `AGENCY_READER`, and `CITIZEN`. Prefer tests that exercise real permissions and role-specific workflows over duplicate login checks.
    - How: use the seeded six accounts via the `login(page, creds)` helper and, per role, add one positive test (an allowed workflow succeeds) and one negative test (a forbidden route/endpoint returns 403 or is hidden in the UI). Extend `test_authz.spec.ts` rather than duplicating login-only checks.

19. Add a periodic API/UI coverage check.
    - Goal: prevent the UI, generated OpenAPI client, and Playwright coverage from drifting after the initial gap is closed.
    - Clarification: add this only after items 17 and 18 are complete. The periodic check should report what is missing; it should not force noisy, endpoint-by-endpoint coverage that adds no product value.
    - How: add a small Node script that parses the `ui/api-docs.json` operations and diffs them against the generated client methods and the Playwright-covered operations, reporting gaps only (advisory, non-failing). Wire it into `doctor` beside the existing OpenAPI drift step. Do this after 17 and 18.

20. Support English and Slovak UI locales.
    - Goal: full EN/SK localization with translations that cannot silently drift apart.
    - Clarification: the date-format policy must come from the same locale layer — align with
      task 11 (single formatter source of truth) rather than a separate mechanism.
    - How: introduce react-i18next (or the existing environment-strings mechanism if one is
      ported) with one JSON resource per locale; add a key-parity check (script comparing EN/SK
      key sets, wired into lint/doctor) so a missing translation fails the gate; locale-aware
      date formatting flows through the task-11 helper; add a Playwright test toggling locale.

21. Write a lightweight threat model.
    - Goal: unblock the deferred TLS/packaging/secret-management items, which SECURITY.md and
      UPGRADE_PLAN.md explicitly gate on "after a threat model exists" — no task creates one.
    - Clarification: one short STRIDE-lite doc over the registry surface (actors, trust
      boundaries, top abuse cases), not an enterprise artifact.
    - How: `docs/THREAT_MODEL.md` with a data-flow diagram, per-boundary threats, and a
      mapping to existing controls / residual-gap tasks. ASCII Slovak per docs convention.

22. Schedule audit-chain self-verification.
    - Goal: tamper-evidence that is checked continuously, not only when someone calls the
      verification endpoint.
    - Clarification: low priority; reuses the existing chain-verification service.
    - How: a `@Scheduled` job running the existing verification, exposing a Micrometer
      gauge/counter (`audit.chain.valid`) and logging a security event on failure. The same job
      publishes the chain-head hash as an external anchor (WORM storage or a signed log outside the
      database) and checks the head against the latest anchor, because a database writer can
      recompute the whole chain (see SECURITY.md, audit trail).

23. Add a docs link-and-reference check to doctor.
    - Goal: broken relative links and references to deleted files get caught mechanically —
      documentation cleanups keep removing link targets.
    - How: `lychee` (offline mode, internal links only) over `*.md` as an advisory doctor step.

24. Decide the fate of performancetest/TechDemo.jmx.
    - Goal: no undocumented, unwired assets in the repo.
    - How: either document how/when to run it (README or an ADR note) and verify it works
      against the current API, or delete it.

25. Define availability targets and DR posture in an ADR.
    - Goal: written RTO/RPO assumptions that backup, HA, and deployment decisions can be
      reasoned against — currently nothing states how much downtime or data loss is acceptable.
    - Clarification: Phase 1 is a single instance with no failover site. RPO/RTO are defined per deployment (SLA), with the baseline that daily backups + PITR on managed PostgreSQL give RPO in minutes. A failover/B-site variant is documented but conditional on customer-defined RPO/RTO that backups cannot meet.
    - How: write `docs/ADR/0013-availability-dr-posture.md` covering: accepted
      single-point-of-failure risk for the demo, RPO/RTO as deployment-time SLA parameters,
      "replication is not backup" noted, and the activation conditions for any HA upgrade.

26. Add a backup and tested-restore procedure.
    - Goal: a defined, rehearsed path from "database lost" back to a running system — the dual
      of persistence that does not exist today.
    - Clarification: Automated daily backups plus WAL/PITR once the PostgreSQL profile (task 6) exists; backups are encrypted (they contain personal data), stored in a second location, kept in the EU region; restore and rollback are tested before any production use. For local H2 the answer is "disposable, recreated by Flyway" — state that explicitly.
    - How: document the procedure with the PostgreSQL-profile work in task 6 and add a
      restore rehearsal step (restore a backup into a fresh instance, run the audit-chain
      verification against it) to the operations runbook from task 30.

27. Adopt the three-category log retention model.
    - Goal: every log has a category, a retention period, and an enforced deletion — today
      retention is undefined for all logs.
    - Clarification: (1) audit records — who did what with data, including reads/exports/prints — minimum 10 years, append-only in the database; (2) security logs — logins, failures, permission changes, IPs — 2-3 years, separate files/directories; (3) operational/error logs — 14-30 days, separate from security logs. No personal data in readable form in any log file; anonymous IDs only. Extends task 3.
    - How: map existing surfaces onto the categories (`AUDIT.*` tables = category 1,
      `SECURITY_EVENT` = category 2, application logs = category 3), configure Logback
      rotation/retention per category, and record the model + final retention values in the
      logging note from task 3 and SECURITY.md.

28. Plan audit-trail growth: partitioning and archival.
    - Goal: the append-only audit chain must survive years of production growth — read-access
      auditing especially grows fast, and nothing defines archival today.
    - Clarification: Time-based partitioning of the audit table is part of the design, not a mitigation, and old partitions are archived per the retention model (task 27). This template keeps its SHA-256 hash chain, so archival must preserve chain verifiability across archived segments.
    - How: design the partition/archive boundary so each archived segment carries the chain
      anchor needed to verify it independently; implement with the PostgreSQL profile (task 6)
      via `-- PG-delta:` partitioning; on H2 document the design only.

29. Define versioning, release, and rollback.
    - Goal: a repeatable release process with a rollback path — the repo currently cuts no
      versions and has no defined way back from a bad deploy.
    - Clarification: `main` always deployable, short feature branches with PR review, conventional commits with scope, one semver tag for the whole product (no per-component versions), release notes compiled from changelogs, and a rollback plan for every production deployment (previous JAR + Flyway-compatible schema reversal).
    - How: adopt the branching/commit convention in CLAUDE.md, add a tagging + release-notes
      procedure, and define the Flyway forward-compatibility rule (new migrations must not
      break the previous app version) so rollback stays possible.

30. Write the operations runbook with incident response.
    - Goal: every action a human must perform in production has a written, rehearsable
      procedure; today none exist.
    - Clarification: On a personal-data breach the processor notifies the controller without undue delay, at latest within 24 hours of discovery; the controller notifies the supervisory authority within 72 hours; the procedure is a written internal directive, plus an at-least-yearly access review.
    - How: `docs/OPERATIONS.md` covering start/stop/upgrade, backup/restore (task 26), log and
      audit handling (tasks 27-28), lockout/security-event response, breach notification
      timeline with roles, and the periodic access-review checklist.

31. Define the data deletion and retention policy.
    - Goal: an explicit policy for what may be deleted, what must be retained, and how the
      GDPR erasure right interacts with statutory registry retention.
    - Clarification: Locked/registered records are never physically deleted (statutory retention and permanent historical value — Art. 17 does not apply unconditionally); draft or erroneous records are soft-deleted (reversible, audited); physical erasure happens only for an approved Art. 17 request in the scope the controller/DPO defines; every deletion, soft or physical, is audited.
    - How: verify the current GDPR workflow and person aggregate against this policy, add the
      soft-delete state where missing, wire physical erasure to the DSR approval flow only,
      and record the policy in SECURITY.md.

32. Add DSR deadline tracking.
    - Goal: the GDPR workflow enforces the Art. 12 clock — one month to respond, extensions
      handled explicitly — instead of leaving deadlines to memory.
    - Clarification: currently an accepted cut in `db/openapi.yaml`; for production it is a
      legal obligation, and the DPO needs overdue requests surfaced, not discovered.
    - How: add due-date + extension fields to the DSR entity, compute status server-side,
      surface overdue/approaching requests in the DPO view, and cover with a Playwright test.
      Cross-check against the task 16 triage so the contract moves with it.

33. Add user lifecycle management.
    - Goal: accounts can be provisioned, disabled, and reset in production — today users exist
      only as local-profile seeds, so provision/deprovision has no implementation at all.
    - Clarification: Password + email reset as the base flow, strong second factor mandatory in production (aligns with task 7), all account and permission changes audited, and roles granted per the authorization matrix.
    - How: a SUPERVISOR-only admin surface (API + minimal UI) for create/disable/role-assign/
      force-reset, every change written to the audit trail, plus a documented periodic access
      review step in the runbook (task 30).

34. Adopt the no-prod-access and synthetic-data rule.
    - Goal: make explicit that development and testing never touch real personal data — the
      template ships the rule so forks inherit it.
    - Clarification: Development and test run exclusively on synthetic or anonymized data; real data lives only in customer-side UAT/PROD; exceptional production access follows a documented procedure with MFA; logs and crash reports are sanitized (record identifiers, never personal field content) before leaving the environment.
    - How: add the rule to SECURITY.md, verify the seeded demo data is fully synthetic, and
      note the sanitization expectation in the logging note from task 3.

35. Return the UI toolchain to supported peer ranges.
    - Goal: drop `--legacy-peer-deps` and move to TypeScript 7 once the lint and bundling tools support it.
    - Clarification: `eslint-plugin-react` 7.x declares ESLint <= 9 and runs on ESLint 10 only with an explicit `settings.react.version`. TypeScript 7 has no classic compiler API, so `ts-loader` and `typescript-eslint` (TypeScript < 6.1) cannot use it. The source already compiles cleanly under `tsc` 7.
    - How: watch for an ESLint 10 release of `eslint-plugin-react` (or move to `@eslint-react/eslint-plugin`) and a TypeScript 7 release of `typescript-eslint`. Then restore `"version": "detect"`, bump TypeScript, replace `ts-loader` if it still needs the classic API, and drop `--legacy-peer-deps` from CircleCI, `ui/scripts/build.sh`, and CLAUDE.md.

36. **[Critical]** **[VERIFIED]** Resolve the OpenAPI source of truth.
    - Goal: one API contract. TASKS.md declares `db/openapi.yaml`, while [ADR-0006](docs/ADR/0006-rest-openapi-generated-client.md), `docs/ARCHITECTURE.md`, `ui/package.json` and the tests use the springdoc spec in `ui/api-docs.json`.
    - Clarification: affects task 15. Do not build task 15's dual-contract gate.
    - Result: code-first kept. ADR-0006 states that the springdoc output (`ui/api-docs.json`) is the only contract; `db/openapi.yaml`, `db/DESIGN.md` §10 and `docs/ARCHITECTURE.md` call it a design reference; task 15 is withdrawn and tasks 16, 17 and 19 point at `ui/api-docs.json`.
    - How: keep the accepted code-first model and demote `db/openapi.yaml` to a design reference, or supersede ADR-0006 and migrate to contract-first on purpose.

37. **[Critical]** **[VERIFIED]** Make audit integrity and audit transactions correct.
    - Goal: the audit chain proves what it claims. `AuditService` hashes table, action, row and time, but leaves out actor, role, request ID, legal basis and client address. Several GDPR audit calls carry no old/new row identifier. A database writer can rewrite the whole chain and its head.
    - Clarification: **[High]** read-access audits can be lost in production. Personal-data reads are `@Transactional(readOnly=true)` and call `AccessLogService.record()` inside that read-only transaction; test transactions mask this. This task precedes tasks 22, 27 and 28.
    - How: define a canonical audit-event payload with the entity ID and all security-relevant metadata; define write-audit and read-audit transaction semantics and the behaviour when audit persistence fails; add a transaction-boundary integration test without an enclosing test transaction; add tests that detect metadata and chain tampering; document tamper evidence versus tamper resistance and consider external anchoring for production.
    - Result: `AuditEvent` is the canonical payload (entity ID, actor, role, client address, request ID, legal basis, rows, time). V9 adds `ENTITY_ID` and `PAYLOAD_VERSION`; version 2 hashes every field with length prefixes, and version 1 rows stay verifiable. Every audit call passes the entity ID. Fail closed: `AuditService.record` requires a read-write transaction (`MANDATORY`, read-only rejected); `AccessLogService.record` runs in `REQUIRES_NEW`, and a failure fails the read. Tests: `AuditServiceTest` (tampering with each metadata field, v1/v2 chain, separator shifting, read-only guard), `RegistryDomainIT` (actor edit breaks the chain), `AuditTransactionIT` (no enclosing test transaction), `AccessLogFailClosedIT`. SECURITY.md documents tamper evidence versus tamper resistance; task 22 now includes external anchoring.
    - Verification (2026-12-02, round 2): TOFIX. Chain, v1/v2 payload, V9, MANDATORY/read-only guard, REQUIRES_NEW access log, tests, `mvnw clean verify` (39 unit, 69 IT), Semgrep 0, Sonar 0 vulnerabilities and CI on 0342383 are OK. Gap: no caller sets the legal basis. No `AuditEvent` call uses `.legalBasis(...)`, and every `AccessLogService.record` call passes `null`, although consents, disclosures and religion carry one. The hash covers an always-empty field, so the goal "legal basis in the chain" is not met. Fix: pass the legal basis where the change or read has one. Nits: `GdprApiService.audit` uses `String.valueOf(entityId)`, which turns a null ID into "null" past the `requireNonNull` check; REQUIRES_NEW holds a second pool connection per personal-data read (pool sizing for task 6). Round limit reached: the fix needs a manual verification.
    - Fix (2026-12-02): `auditlog.LegalBasis` defines the codes. Registry, vital-record, DSR and consent changes record `art6_1c`; religion and disclosures record their own basis; death-medical writes and reads record `art9_2g_public_interest`; the agency view records `art6_1e`; `/me` and the Art. 15 export record `art15`. Every read-access entry now carries its basis. `GdprApiService.audit` uses `Objects.toString(entityId, null)`, so a null ID fails the `requireNonNull` check. Test: `RegistryGdprAuditIT.auditAndAccessEntriesCarryTheLegalBasis`. The pool-sizing nit is now part of task 6.
    - Verification (2026-12-03, round 3, last): TOFIX. adf5a45 is OK for every audit and access-log call except one: `RegistryPersonApiService.getReligion` (line 259) logs the religion read with the 4-argument `logAccess`, so the entry gets `art6_1c`. Religion is Art. 9 data and each row carries its own basis (for example `art9_2a_consent`); the write path uses it. Fix: load the rows first and log their distinct `legalBasis` values; add a religion-read assertion to `RegistryGdprAuditIT`, and filter its DSR audit row by table name as well as ID. Round limit reached: the fix needs a manual verification.
    - Fix (2026-12-03, round 3): `RegistryPersonApiService.getReligion` loads the current rows first and logs their distinct `legalBasis` values (sorted, comma-separated; `art6_1c` only when no row exists). `RegistryGdprAuditIT.auditAndAccessEntriesCarryTheLegalBasis` reads the religion of a person with a consent-based row and asserts `art9_2a_consent` on the access entry; its DSR audit row is filtered by table name and ID.
    - Verification (2026-12-03, re-check 1 of 3): OK, c691cfe. The religion read logs the distinct row bases (`varchar(32)` codes fit the 255 access-log column); `RegistryGdprAuditIT` asserts `art9_2a_consent` and filters the DSR row by table and ID.

38. **[High]** **[VERIFIED]** Make the `prod` profile fail-fast until a production target exists.
    - Goal: no half-production profile. `application-prod.properties` has no production datasource and inherits H2 with a blank password, but `SECURITY.md` says to start production with `prod`.
    - Clarification: affects tasks 6 and 8. Production work starts only after the production activation gate (task 46).
    - How: make `prod` refuse to start without an explicit production datasource, or implement tasks 6 and 8 together as one epic.
    - Result: `ProdDatasourceGuard` fails a `prod` start before any bean is created when the datasource URL is missing or H2, or the credentials are blank. `application-prod.properties` reads `APP_DATASOURCE_*`. Tests: `ProdDatasourceGuardTest`, `ProdProfileStartupIT`. SECURITY.md documents the variables.
    - Verification (2026-12-02): OK. The guard reads the effective properties, so `SPRING_DATASOURCE_*` overrides are checked too. `mvnw clean verify` (62 IT incl. `ProdProfileStartupIT`) and CI green on 23388ae.

39. **[High]** **[VERIFIED]** Keep the Flyway migration history (withdraw task 5).
    - Goal: persistent local and deployed databases keep migrating. Squashing V1-V8 invalidates applied Flyway checksums; H2 file mode is persistent, not disposable.
    - Clarification: task 5 treats Git as migration history. Flyway migrations are runtime compatibility history.
    - How: remove task 5, unless a deliberate one-time reset milestone with a documented database wipe is agreed.
    - Result: task 5 removed. CLAUDE.md states that applied migrations are immutable.
    - Verification (2026-12-02): OK. Comment: no gate enforces the immutability rule. `verify` and CI start on a fresh database, so an edited `V<n>__` file passes; task 75 adds the gate.

40. **[High]** **[VERIFIED]** Define the real dependency rules before ArchUnit.
    - Goal: architecture tests enforce rules the code follows. Task 12's "no cross-feature imports" conflicts with legitimate dependencies in `GdprApiService` and `RegistryPersonApiService`, and `docs/ARCHITECTURE.md` does not declare that rule.
    - Clarification: affects task 12.
    - How: document allowed dependency directions in `docs/ARCHITECTURE.md`, then enforce cycles, controller/repository boundaries and infrastructure direction.
    - Result: `docs/ARCHITECTURE.md` "Dependency rules" lists six rules derived from the import graph; task 12 now points at them. The one violation (`infrastructure.api` imported `auth.exception.UnauthorizedException`) is fixed: the exception moved to `infrastructure.api`.
    - Verification (2026-12-02, round 2): OK, rule 4 fixed in d3e6fd2.
    - Verification (2026-12-02): TOFIX. Rule 4 in `docs/ARCHITECTURE.md` allows a controller only its own feature's services, `auth.CurrentUser` and `infrastructure.api`, but `registry.api.MeController` imports `auditlog.api.AccessLogEntryDTO`. Rule 5 allows that DTO for an `api` package. Say in rule 4 that controllers may use the DTOs that rule 5 allows, or task 12's ArchUnit rule fails on `MeController`. Rules 1 and 3 match the code; `mvnw clean verify` and CI are green on 7fa2cd5.
    - Fix (2026-12-02): rule 4 now allows controllers the DTOs that rule 5 allows for their `api` package, with `MeController` as the example. A controller-level import check confirms that no other controller imports another feature's package.

41. **[High]** **[VERIFIED]** Design the PostgreSQL migration topology and invariant ownership.
    - Goal: one owner per invariant. Task 6 adds RLS, triggers, exclusion constraints and partitioning while the application still enforces the same rules.
    - Clarification: affects task 6. PostgreSQL tests stay an opt-in profile or job, not normal `verify` (ADR-0003, ADR-0008).
    - How: define common versus PostgreSQL-only Flyway locations and an enforcement-ownership matrix (application versus database). Avoid duplicate auditing and conflicting enforcement.
    - Result: [ADR-0013](docs/ADR/0013-postgresql-migration-topology.md) defines the two Flyway locations and the ownership matrix; `db/DESIGN.md` §12.2 and task 6 point at it.

42. Define the time model.
    - Goal: deterministic, testable time. The code calls `LocalDate.now()` and `LocalDateTime.now()` directly.
    - How: inject a `Clock`; fix the legal/business timezone; use `Instant` or an offset-aware type for audit and security events and calendar dates for registry data; test month-end, leap-year, timezone and DSR deadline behaviour.

43. Define the crypto-key lifecycle.
    - Goal: national-ID encryption and HMAC keys have a full lifecycle, not only an environment variable.
    - How: define creation, versioning, rotation, re-encryption, recovery and retirement.

44. Define the rate-limiter trust boundary.
    - Goal: task 2 stops distributed attacks against one account. A combined username-plus-IP counter does not.
    - Clarification: rewrite of task 2's design.
    - How: separate per-account and per-source limits; trusted reverse-proxy handling; single-instance versus clustered behaviour; generic responses with `Retry-After`; reset and unlock semantics; metrics and privacy-aware security logging.

45. Define the session lifecycle.
    - Goal: sessions end when they should.
    - How: idle and absolute timeouts; invalidation after password or role changes; concurrent-session policy; clustered session ownership if clustering is activated.

46. Add a production activation gate.
    - Goal: production tasks start only with a named deployment target and owner, the threat model (task 21), data classification, a legal applicability review, and RPO/RTO and availability decisions.
    - How: list the gate in this file and make tasks 6, 8, 22, 25-33 depend on it.

47. Classify log and audit data.
    - Goal: resolve the contradiction between "no PII in logs" and audit records that store usernames, person IDs and IP addresses.
    - How: separate operational logs from controlled audit stores; specify minimisation, access control and retention for each.

48. Correct stale and contradictory tasks, and split the list into lanes.
    - Goal: the task list is executable in order and matches the code.
    - Clarification: Tasks 10 and 11 belong with task 14's unit-test layer. Task 11 (fixed Slovak date format) conflicts with task 20 (locale-driven formatting). Task 20: `react-i18next` is already configured in `ui/src/common/i18n.ts`; the work is English, language switching and key parity. Task 4: only `health` is exposed, so an authenticated `/actuator/loggers` returns 404, not 200. Task 3 prescribes an implementation; Boot's structured logging needs a compatible encoder in the custom `logback-spring.xml`. Task 13 proposes PIT, which ADR-0010 rejected. Task 18: negative authorization belongs in MockMvc tests, not Playwright. Task 26 references task 30, which comes later. Task 32: `DataSubjectRequest` already has `receivedAt`/`dueAt`; the work is extension, state machine and overdue handling. Task 7: Spring Security 7 has no built-in TOTP; per-user secrets belong in an encrypted identity store, not a secret manager. Task 30: GDPR requires processor notification "without undue delay"; a 24-hour limit is contractual and must be labelled so.
    - How: restructure into `Now`, `Product-scope decisions` and `Conditional production work` lanes, following the recommended order in [the review](docs/reviews/tasks_review_2026-07-28_094656.md).

49. **[Critical] [Gated: task 46]** **[VERIFIED]** Add production secret management.
    - Goal: no production secret (database password, national-ID keys, SMTP credentials) lives in an environment file, a repository, or infrastructure state.
    - Clarification: `SECURITY.md` lists secret management as deferred, but no task owns it. Task 43 defines the key lifecycle; this task defines where secrets live and how the application reads them.
    - How: one secret store per environment with RBAC, soft-delete and purge protection, reachable only over a private endpoint; the application reads it through a workload/managed identity, not a static credential; infrastructure code generates passwords as write-only values so they never reach state; yearly rotation plus immediate rotation on compromise, written into the runbook (task 30).
    - Result: `infra/azure/keyvault.tf`: Key Vault per environment with RBAC only, soft delete (90 days), purge protection, no public access (a temporary operator IP allowlist is the only exception), private endpoint with private DNS. The web app and its staging slot read secrets through Key Vault references with their system-assigned managed identities (Key Vault Secrets User); only a PIM-activated group may write (Secrets Officer). Terraform creates no secret values; the PostgreSQL admin password is a write-only ephemeral value; the app connects to PostgreSQL passwordless with its managed identity (needs task 6). Runbook: set and rotate secrets from a file, never on the command line; yearly rotation and rotation on compromise; key rotation needs re-encryption (task 43). Not applied.
    - Verification (2026-12-03): OK. Key Vault RBAC-only, purge protection, default Deny, private endpoint; per-slot Secrets User identities; no secret values in Terraform. Comment: Key Vault references can stay unresolved on the first start, because the role assignments follow the web app; document a restart after the first apply.

50. **[Critical] [Gated: task 46]** **[VERIFIED]** Define the TLS boundary and edge protection.
    - Goal: the application is reachable only over HTTPS through a protected edge.
    - Clarification: `SECURITY.md` lists TLS termination as deferred with no task. The `prod` profile already sets the Secure cookie flag; nothing defines the proxy, HSTS, or the edge.
    - How: TLS 1.2 minimum (1.3 preferred), HTTP-to-HTTPS redirect, HSTS for at least one year, `server.forward-headers-strategy` set for the trusted proxy (aligns with task 44), a WAF in prevention mode with a per-IP rate rule at the edge, and the application accepting traffic only from the edge. Add an integration test that asserts the security headers (HSTS, `X-Content-Type-Options`, CSP) under the `prod` profile.
    - Result: `infra/azure/frontdoor.tf`: Front Door Premium with HTTPS redirect, TLS 1.2 minimum, managed certificate, WAF in prevention mode (default rule set 2.1, bot manager, per-IP rate rule); App Service admits only the Front Door service tag with this profile's `X-Azure-FDID`, SCM only `deploy_ip_ranges`. App: explicit HSTS (one year, subdomains) in `SecurityConfig`; profile `azure` trusts `X-Forwarded-Proto` and `X-Azure-ClientIP` (`server.forward-headers-strategy=native`). Tests: `SecurityHeadersIT` (HSTS, nosniff, frame options, CSP, referrer policy; under the `it` profile, because `prod` needs task 6), `EdgeClientAddressIT` (real Tomcat: the forwarded address keys the rate limit). Runbook: custom domain, `testssl.sh` after edge changes. Not applied.
    - Verification (2026-12-03): OK. Front Door Premium only entry, WAF Prevention (DRS 2.1, bot, rate rule), origin locked to the service tag plus `X-Azure-FDID`, TLS 1.2, HSTS only on secure requests (`SecurityHeadersIT`). Comments: `application-azure.properties` sets `internal-proxies=.*`, safe only through the access restrictions; the staging slot also admits `deploy_ip_ranges`, which can forge forwarded headers there; say so in SECURITY.md. Pin `minimum_tls_version` in the Front Door custom domain.

51. **[High]** **[VERIFIED]** Add an outbound email capability.
    - Goal: the application can send transactional email. MFA one-time codes (task 7), account activation and password reset (tasks 33, 52), and notifications all depend on it; today there is no mail support.
    - Clarification: keep the local loop Docker-free — use an in-process SMTP test server (for example GreenMail) in tests, not a container.
    - How: `spring-boot-starter-mail` over SMTP 587 with STARTTLS, credentials from the secret store (task 49); asynchronous sending with retry; mail availability exposed as a metric, not as part of `/actuator/health`, so a mail outage does not mark the application down; SPF, DKIM and DMARC for every deployed sender domain.
    - Result: `infrastructure.mail.MailService` with `spring-boot-starter-mail`: asynchronous sending on a private pool, retry with exponential backoff (`app.mail.max-retries`, `app.mail.initial-delay`), counter `mail.messages` by outcome, `management.health.mail.enabled=false`. Port 587 with mandatory STARTTLS and AUTH in `application.properties`; mail stays off until `SPRING_MAIL_HOST` is set. `OutboundMail` rejects header injection. SECURITY.md lists the variables and the SPF/DKIM/DMARC requirement (DNS records belong to the deployment, task 55). Tests: `MailServiceTest` (retry, failure, disabled, injection), `MailServiceIT` (GreenMail, no Docker).
    - Verification (2026-12-03): OK. Credentials from env only, STARTTLS and AUTH required, mail off without `SPRING_MAIL_HOST`, CR/LF and address validation in `OutboundMail`, failures logged without recipient. Comments: set `mail.smtp.ssl.checkserveridentity=true` explicitly; a full send queue throws `RejectedExecutionException` into the request.

52. **[High]** **[VERIFIED]** Add email-token account flows and a password policy.
    - Goal: users activate accounts and reset passwords themselves through secure, single-use links; passwords follow a written policy.
    - Clarification: extends task 33 (admin-side lifecycle) and needs task 51. Token lifetimes to adopt as defaults: activation 72 hours, reset 30 minutes, one-time login code 10 minutes.
    - How: store only a hash of each token, single use, invalidate all sessions on password change (task 45); generic responses that do not reveal whether an account exists; per-account and per-source limits from task 44; complexity and history rules; every account event to `AUDIT.SECURITY_EVENT`; Playwright tests for activation, reset and expired-token paths.
    - Result (scope agreed 2026-12-02: reset, policy and limits; activation waits for task 33): `PasswordResetService` with hashed single-use 30-minute tokens in the URL fragment, generic answers, older tokens invalidated, all sessions expired via `SessionRegistry`; `PasswordPolicy` (length, classes, username, block list) plus no reuse of the last five passwords (`PASSWORD_HISTORY`); `AttemptLimiter` per source and per account; events `password_reset_requested`, `password_reset`, `rate_limited` (V10 widens the `SECURITY_EVENT` vocabulary); UI pages `/forgot-password` and `/reset-password`. Tests: `PasswordPolicyTest`, `AttemptLimiterTest`, `PasswordResetIT` (expired token, reuse, session expiry, limits), Playwright `test_password_reset.spec.ts` with an SMTP sink (used-link path; true expiry is in the IT). Open: activation links (task 33) and one-time login codes (task 7) reuse this token design.
    - Verification (2026-12-03): TOFIX. `PasswordPolicy` allows 128 characters, but `BCryptPasswordEncoder` (Spring Security 7) throws on more than 72 bytes, so a valid long password (about 37 characters with diacritics) ends the reset with 500 at `PasswordResetService` encode. Fix: limit to 72 UTF-8 bytes in `PasswordPolicy` (`too_long`), align SECURITY.md, add `@Size` on `ResetConfirmDTO.newPassword`, add a 73-byte test. Also fix in the same change: `confirm` can accept one token twice under concurrent requests; use a conditional update (`USED_AT is null`) and check the row count. Comments: an invalid stored email makes the `OutboundMail` constructor throw, so the request returns 500 instead of 202 and reveals the account; the unknown-address branch does less work (timing); used and expired tokens and old history rows are never purged.
    - Fix (2026-12-03): `PasswordPolicy` limits a password to 72 UTF-8 bytes (`too_long`); `ResetConfirmDTO.newPassword` has `@Size(max = 72)`; SECURITY.md and the UI message say so; `PasswordPolicyTest` covers 72 bytes and a 38-character, 73-byte password, and `PasswordResetIT` checks that the 73-byte password gets 400 `too_long` and keeps the token. `confirm` spends the token with a conditional update (`USED_AT is null`) and accepts only a row count of 1 (`PasswordResetIT.aTokenIsMarkedUsedOnlyOnce`). An invalid stored address now ends the request like an unknown address (202, no mail, a `warning` security event) instead of 500. Open, not in this fix: the unknown-address branch is faster (timing), and used tokens and old history rows are not purged. S2: `mvnw clean verify` exit 0, E2E 29/29, OpenAPI drift in sync.
    - Verification (2026-12-03, re-check 1 of 3): OK, 1ded96f. 72-byte UTF-8 limit before encoding, `@Size(max = 72)`, 73-byte tests; `markUsed` conditional update with row-count check runs before the password change in one transaction; an invalid stored address answers 202. Timing and purge stay open as noted.

53. **[High]** **[VERIFIED]** Add request correlation and structured logs.
    - Goal: one request can be followed from the browser through every log line to the audit record.
    - Clarification: `AuditLog` and `AccessLog` already have a `requestId` column, but no filter creates or propagates the ID, and logs are plain text. Task 3 verifies logging; this task implements the missing correlation.
    - How: a servlet filter that accepts or creates a W3C `traceparent`, puts trace ID, span ID and client address in the MDC, returns `traceparent` on the response, and feeds the audit `requestId`; ECS JSON logs to stdout under `prod` (compatible encoder in `logback-spring.xml`); slow-query logging above 500 ms; the UI shows the trace ID in its error dialog so users can report it.
    - Result: `infrastructure.web.TraceContextFilter` (highest precedence, before Spring Security) accepts a valid `traceparent` or starts a trace, fills the MDC (`traceId`, `spanId`, `clientAddr`), returns `traceparent` (CORS-exposed); audit and access-log entries fall back to the trace ID as request ID. `logback-spring.xml`: trace ID in the text pattern; under `prod` ECS JSON on stdout via Boot's `StructuredLogEncoder` (`logging.structured.ecs.service.name`). Slow queries over 500 ms via `hibernate.session.events.log.LOG_QUERIES_SLOWER_THAN_MS`. UI: the error dialog shows the trace ID. Tests: `TraceContextFilterTest`, `TraceCorrelationIT` (audit request ID, 401 with trace), the prod startup IT now emits ECS JSON, Playwright `test_authentication` checks the trace ID in the dialog.
    - Verification (2026-12-03): OK. Anchored `traceparent` validation, MDC cleared in `finally`, filter before Spring Security, trace ID as request-ID fallback. Comments: a caller-supplied `X-Request-Id` is not validated; a value over 255 characters fails the fail-closed access-log insert and the read returns 500 (validate `[A-Za-z0-9._-]{1,64}` or always use the trace ID). Error dispatch lines have no trace ID; trace flags are always `01`; `ErrorModal` can show a stale trace ID.

54. **[High]** **[VERIFIED]** Add dynamic security testing to the gate.
    - Goal: the running application is scanned for vulnerabilities, not only the source and dependencies.
    - Clarification: the current gate is static only (Semgrep, Sonar, Trivy, FOSSA). Run DAST as an opt-in `doctor` step and a CI job, not inside `mvnw verify` (ADR-0008 keeps `verify` Docker-free).
    - How: OWASP ZAP baseline scan against the E2E servers (advisory first, then fail on HIGH); an automated authorization-matrix sweep that calls every endpoint with every seeded role and compares the result with the `SECURITY.md` matrix; `testssl.sh` against a deployed environment once task 50 exists.
    - Result: `AuthorizationMatrixIT` (in `mvnw verify`) sweeps every endpoint as every role (method security through the controller proxy) and as an anonymous caller (HTTP 401), compares with the matrix, and fails on an unclassified endpoint; it found that SECURITY.md listed the PDF extract for DPO_OFFICER while the code allows only CLERK and SUPERVISOR (SECURITY.md corrected; the code wins). `scripts/dast_scan.sh` runs the ZAP Automation Framework plan `scripts/dast/zap-plan.yaml` (OpenAPI import, passive and active scan) against the API, with local ZAP or Docker; advisory, `DAST_STRICT=1` blocks on HIGH. Runs weekly in `.github/workflows/dast.yml` and in `DOCTOR_DAST=1 ./doctor` (stage S5). First baseline (docs/zap): 0 high, 0 medium; the missing SameSite on the CSRF cookie was fixed, the remaining low alert (CSRF cookie without HttpOnly) is intended. Open: an authenticated ZAP scan and the SPA; `testssl.sh` waits for task 50.
    - Triage (2026-12-02, release check for v0.3.0): ZAP reported one HIGH "SQL Injection" (boolean-based, 26 instances, all anonymous POSTs to `/api`). False positive: without a session and CSRF token the filter chain rejects these requests before any controller runs, writes use JPA with bound parameters, and the only native query (`CodelistService`) is allowlisted and not on these paths. The heuristic saw differing error bodies (timestamp, path). The authenticated scan above removes this noise.
    - Verification (2026-12-03): OK. The authorization matrix comes from the live handler mappings and fails on unmapped endpoints and role drift; ZAP is opt-in, no Docker in the normal loop; the SQL-injection false positive matches `CodelistService` (allowlist keys only). Comments: the 'First baseline (docs/zap): 0 high' line contradicts the triage line and `docs/zap/` is no longer committed; add a URL-scoped ZAP alert filter before `DAST_STRICT=1`; the sweep does not check the filter-level `/actuator/**` rule.

55. **[High] [Gated: task 46]** **[VERIFIED]** Build a reference infrastructure-as-code deployment.
    - Goal: a reproducible deployment that a fork can adopt, instead of a hand-built environment.
    - Clarification: ADR-0007 rejects a supported deployment for the template. Write a superseding ADR for the chosen target before any code. Include: application runtime, managed PostgreSQL with private access only, private network and DNS, secret store (task 49), edge/WAF (task 50), backup vault (task 26), monitoring (task 57), and admin access through a bastion with just-in-time privileged roles and break-glass accounts.
    - How: Terraform with remote state per environment; two-person review for `plan` and `apply` on production; `trivy config` on the IaC in the security gate; disaster recovery documented as a cold rebuild from IaC plus point-in-time restore.
    - Result (target agreed 2026-12-02: Azure): [ADR-0014](docs/ADR/0014-azure-reference-deployment.md) supersedes ADR-0007. `infra/azure`: VNet with delegated subnets, App Service (Java 21, staging slot, VNet integration, no FTP or basic publishing), PostgreSQL Flexible Server (private access, TLS required, PITR, geo-redundant backup, optional zone-redundant HA, Entra ID admin group, write-only admin password, connection logging), optional Bastion, remote state per environment. `.github/workflows/infra.yml` checks fmt and validate; the existing Trivy misconfiguration scan covers the Terraform (0 HIGH/CRITICAL; one MEDIUM, AZU-0003 App Service built-in auth, does not apply because the app has its own login). `infra/azure/README.md` holds the two-person plan/apply procedure, DR as a cold rebuild plus PITR, and break-glass access. Not applied to a subscription; PIM and break-glass accounts are Entra ID configuration outside Terraform. Key Vault (49), edge (50) and monitoring (57) follow in their own commits.
    - Fix (2026-12-02): Bastion alone had no target; `enable_bastion` now also creates a private jumpbox VM (no public IP, Entra ID SSH login for the PostgreSQL admin group, host encryption, platform patching, break-glass SSH key for an Entra ID outage).
    - Verification (2026-12-03): TOFIX. `infra/azure/bastion.tf:10` (`cidrsubnet(var.address_space, 10, 16)` = 10.40.4.0/26) overlaps `bastion.tf:47` (`cidrsubnet(var.address_space, 8, 4)` = 10.40.4.0/24), so apply fails whenever `enable_bastion = true` (the prod example). Introduced by 8d3bdf9; `terraform validate` cannot catch it. Fix: use `cidrsubnet(var.address_space, 8, 5)` for the admin subnet. Comments: ADR-0014 'Admin access' still names Bastion only (add the jumpbox and Entra ID SSH login); jumpbox role 'Virtual Machine Administrator Login' grants sudo, prefer 'User Login'; `postgres.tf` keeps `password_auth_enabled = true` although Entra-only auth is possible; no diagnostics for Bastion or the jumpbox.
    - Fix (2026-12-03): the admin subnet is `cidrsubnet(var.address_space, 8, 5)` (10.40.5.0/24; Bastion keeps 10.40.4.0/26). The jumpbox role is Virtual Machine User Login (no sudo; the offline break-glass key is the only VM administrator). Bastion sends `BastionAuditLogs` to Log Analytics; jumpbox SSH sign-ins are in the Entra ID sign-in logs. ADR-0014 "Admin access" and the runbook name the jumpbox and Entra ID SSH login. `password_auth_enabled` stays on with a `TODO:` for task 6, because the app still connects with a password. `terraform validate` and Trivy config (HIGH/CRITICAL: 0) pass.
    - Verification (2026-12-03, re-check 1 of 3): OK, ade4e76. Subnets are disjoint (10.40.1-3.0/24, Bastion 10.40.4.0/26, admin 10.40.5.0/24, checked with `terraform console`); jumpbox uses Virtual Machine User Login; Bastion audit logs; ADR-0014 row updated.

56. **[High] [Gated: task 46]** **[VERIFIED]** Produce a deployment package with deploy and rollback scripts.
    - Goal: every release produces one verifiable artifact that is promoted unchanged through all environments.
    - Clarification: extends task 29 (release and rollback process). The database is never rolled back; rollback means the previous package on a forward-compatible schema.
    - How: a Maven profile that bundles the UI build into a single executable JAR; CI publishes the JAR, its SHA-256 checksum and release notes from a `CHANGELOG.md`; a deploy script verifies the checksum, deploys to a staging slot, waits for `/actuator/health`, then swaps; rollback swaps back or redeploys the previous package.
    - Result: Maven profile `bundle-ui` puts the SPA build into the JAR (`classpath:/static`); `WebConfiguration` serves it with a history fallback that never covers `/api`, `/actuator` or the OpenAPI paths; `SecurityConfig` admits anonymous GETs of SPA paths. The inline theme script moved to `theme-init.js`, so the SPA runs under `script-src 'self'`. `.github/workflows/release.yml` builds the package on a version tag and attaches the JAR, its SHA-256 and the `CHANGELOG.md` section to the GitHub release (CHANGELOG.md is new). `scripts/deploy/deploy.sh` verifies the checksum, deploys to the staging slot, waits for health, swaps; `rollback.sh` swaps back; the database is never rolled back (expand/contract). Test: `npm run smoke:package` starts the JAR and checks CSP-clean load, same-origin login, deep-link reload, and that unknown API paths do not return the SPA page. Not run against Azure.
    - Verification (2026-12-03): TOFIX. `scripts/deploy/rollback.sh:21` swaps without checking the staging slot. After a deploy that fails the staging health check, staging holds the broken package and a rollback promotes it; the same after a first deploy or a second rollback. Fix: `deploy.sh` records the release version as a slot setting; `rollback.sh` checks that staging holds the expected previous release and is healthy before the swap.
    - Fix (2026-12-03): `deploy.sh` writes `RELEASE_VERSION` (a normal app setting, so it moves with the package on a swap), clears the staging slot setting `ROLLBACK_READY` before it changes staging, and sets `ROLLBACK_READY` to the swapped-out version only after production is healthy. `rollback.sh` swaps only when staging holds the `ROLLBACK_READY` version, that version differs from production, and staging answers `UP`; after the swap it clears `ROLLBACK_READY`. Checked with stubbed `az`/`curl`: first deploy then rollback refused; second deploy then rollback OK; second rollback refused; failed staging deploy then rollback refused. The runbook describes the refusal cases.
    - Verification (2026-12-03, re-check 1 of 3): OK, dc17fbe. `RELEASE_VERSION` moves with the package; the sticky `ROLLBACK_READY` is cleared before staging changes and set only after a healthy swap; `rollback.sh` refuses after a failed deploy, a first deploy and a second rollback, and checks staging health before the swap.

57. **[High] [Gated: task 46]** **[VERIFIED]** Export metrics and define alerts.
    - Goal: operators learn about outages and degradation from alerts, not from users.
    - Clarification: only Actuator health and Micrometer exist (ADR-0009). Decide which Actuator endpoints are exposed in production and how they are protected (private network or authentication).
    - How: export Micrometer metrics to the chosen monitoring backend; email alerts for health status, 5xx rate, p95 latency, CPU and memory, database CPU and storage, connection-pool saturation, backup failure, mail failure (task 51), and audit-chain validity (task 22). Record thresholds next to the SLOs from task 60.
    - Result: `infra/azure/monitoring.tf`: Application Insights with the Java agent (Micrometer metrics read in-process, so production keeps exposing only `/actuator/health`), Log Analytics with diagnostic logs of the app, PostgreSQL, Key Vault and Front Door/WAF, one email action group. Alerts: health check, 5xx rate and p95 latency (SLO variables `slo_error_rate_percent`, `slo_p95_ms`), App Service CPU and memory, PostgreSQL CPU and storage, PostgreSQL Resource Health (covers failed platform operations such as backups), Hikari pool saturation, mail failures (`mail.messages` outcome failed), audit-chain validity (`audit.chain.valid`, emitted once task 22 exists). Thresholds and the check of metric names after the first deployment are in `infra/azure/README.md`. Not applied.
    - Verification (2026-12-03): OK. Production exposes only `health`; Application Insights reads metrics in-process; alerts for health, 5xx, p95, resources, pool, mail, audit chain; no PII in metric tags. Comments: the audit-chain alert cannot fire until task 22 emits `audit.chain.valid`, and it needs a no-data condition then; the staging slot shares the Application Insights connection, so its traffic counts toward production alerts; the 5xx alert has no minimum request count.

58. **[Medium]** Load frontend configuration at runtime.
    - Goal: one UI build runs in every environment; the backend URL and similar settings change without a rebuild.
    - How: a `config.js` loaded before the bundle sets a typed global config; the UI validates it at startup and fails fast with a clear message; the backend serves it when the UI is bundled into the JAR (task 56).

59. **[Medium] [Gated: task 46]** Define the environment model and promotion rule.
    - Goal: every environment has a written purpose, owner, data class and deployment path.
    - Clarification: extends task 34 (synthetic data rule).
    - How: document DEV, TEST, UAT and PROD: who deploys, which artifact (always the same package, task 56), synthetic data only outside PROD, MFA mandatory in every shared environment, and which environments CI deploys to automatically.

60. **[Medium]** Define SLOs and add a load test.
    - Goal: written performance and availability targets, and a repeatable test that checks them.
    - Clarification: resolves task 24 — replace `performancetest/TechDemo.jmx` if the new test covers it. Load tests stay outside the normal gate.
    - How: SLOs to start from: p95 below 1 s for normal operations, below 8 s for PDF generation, below 1 % 5xx. k6 scripts for baseline, acceptance and soak runs, including a concurrent-edit scenario; data volume from the generator in task 61; results stored under `docs/`.

61. **[Medium]** Add a synthetic data generator.
    - Goal: realistic, volume-scalable test data that is guaranteed not to be personal data.
    - Clarification: needed by task 60 (load test) and task 34 (synthetic-data rule).
    - How: a deterministic, seeded generator that produces persons and vital records for a configurable number of years; Slovak names with diacritics; valid-format but fictitious national IDs; usable against H2 and PostgreSQL.

62. **[Medium]** Make person search diacritic-insensitive.
    - Goal: searching "Stefan" finds "Štefan" and the reverse; Slovak users type without diacritics.
    - Clarification: `PersonDetailRepository` matches with `upper(...) like` — case-insensitive only. The solution must stay ANSI-portable (ADR-0003).
    - How: store a normalized search column computed in the application (`java.text.Normalizer`, strip marks, lower case) and query it; note `unaccent` or an ICU collation as a `-- PG-delta:` option for the PostgreSQL profile; tests with Slovak names.

63. **[Medium]** Limit expensive endpoints.
    - Goal: one user cannot exhaust the server by generating PDFs or exports.
    - Clarification: task 44 covers login only.
    - How: cap concurrent PDF generations, add a generation timeout and a per-user rate limit; return 429 with `Retry-After`; cover with an integration test.

64. **[Medium]** Mask the national identifier by role.
    - Goal: only roles that need the full national ID see it; others see a masked value.
    - Clarification: the ID is encrypted at rest (`NationalIdCryptoService`), but every role allowed to read a person receives it in full.
    - How: define which roles see the full value in the `SECURITY.md` matrix; mask in the API response, not only in the UI; audit every unmasked read; negative tests per role.

65. **[Medium]** Automate the migration backward-compatibility check.
    - Goal: a new migration that breaks the previous application version fails CI, so rollback (task 56) stays possible.
    - Clarification: task 29 defines the forward-compatibility rule; this task enforces it (automation rule).
    - How: a CI job that applies the new migrations, then starts the previous release tag against that schema and runs its smoke tests.

66. **[Medium] [Gated: task 46]** Write the acceptance test procedure and plan a penetration test.
    - Goal: a written, repeatable acceptance procedure with exit criteria, and an independent security test before production.
    - How: list the release-blocking tests (office scoping, role permissions, record state rules, migration compatibility, GDPR workflows); define defect classes with fix deadlines and exit criteria (for example zero class A and B); a grey-box penetration test per OWASP WSTG on the pre-production environment, with findings mapped to defect classes.

67. **[Low]** Test in more browsers and state the supported set.
    - Goal: the supported browsers are written down and tested.
    - Clarification: Playwright runs only Desktop Chrome, while `ui/package.json` browserslist still lists `firefox >= 58`.
    - How: add Firefox and WebKit projects to the smoke suite (full E2E stays on Chrome); align browserslist with the documented support list; document minimum screen resolution.

68. **[Low]** Add a data-import tool pattern.
    - Goal: forks that replace a legacy system have a safe template for bulk import.
    - How: a CLI module that writes only to a staging schema; dry-run by default; a guard against importing the same source batch twice; explicit character-encoding handling; a CSV result report; an anonymization mode that produces test copies. Transformation into the domain model stays in the application.

69. **[Low]** Add frontend developer hygiene.
    - Goal: style and i18n errors are caught before commit.
    - How: a pre-commit hook (husky + lint-staged) running ESLint, Prettier and Stylelint on staged files; an ESLint rule that forbids hardcoded strings in JSX so all text goes through `t()` (supports task 20); axios retry with exponential backoff for idempotent GET requests only.

70. **[Low]** Add report export formats with audit.
    - Goal: users can export lists as CSV/XLSX as well as PDF, and every print and export is audited.
    - How: a shared export service for CSV/XLSX, the same limits as task 63, and an access-log entry for every print and export.

71. **[Low]** Add a periodic maintenance checklist.
    - Goal: recurring operator checks are written down and dated, not remembered.
    - Clarification: extends the runbook from task 30.
    - How: monthly — metric trends, backup status, restore-test result (task 26), IaC drift (`terraform plan` shows no changes), certificate expiry, CVE review; half-yearly — privileged-access recertification; a record template for each run.

72. **[Low]** Write the administrator and user guides.
    - Goal: operators and end users of a fork have a starting point for their manuals.
    - Clarification: task 30 covers operations; this covers the other two audiences.
    - How: `docs/ADMIN_GUIDE.md` (accounts, roles, codelists, configuration, defect reporting) and a user-guide skeleton generated from the UI routes and error messages.

73. Keep all libraries current with a fixed upgrade cadence.
    - Goal: no dependency more than one minor release behind, majors adopted on purpose, and the upgrade work stays small and predictable.
    - Clarification: snapshot 2026-12-02. Python (`db/`) is current. Spring Boot manages most backend versions: never pin a Boot-managed library except for a CVE, and remove the pin when Boot catches up. TypeScript 7 and the `eslint-plugin-react` peer gap are task 35. Jakarta EE APIs and Hibernate 8 arrive with a future Spring Boot major; do not bump them directly.
    - **[VERIFIED 562573f]** How, batch A (one cycle, low risk): merge the open Dependabot PRs after green CI — Maven 3.8.6 -> 3.10.2 with wrapper 3.1.0 -> 3.3.4 (#240, #243), JaCoCo 0.8.16 (#242). Remove the direct `okio-jvm` dependency instead of bumping it (#241): nothing else uses okio, it was added only to pin a CVE fix. Bump Checkstyle 14.5.0 and Playwright 1.65.2. Remove the deprecated `@types/react-bootstrap` stub; react-bootstrap ships its own types. Verify at stage S2. Verification (2026-12-02): TOFIX. `docs/UPGRADE_PLAN.md` "Deferred Work" row 8 still lists the `@types/react-bootstrap` removal as open; remove the row. Code, closed Dependabot PRs #240-#243 and S2 are OK. Round 2: OK, row removed in 0342383. Fix (2026-12-02): row 8 removed from `docs/UPGRADE_PLAN.md`; SECURITY.md also states that `engines` only warns until batch D.
    - **[VERIFIED a3ce9ee]** How, batch B (one cycle, medium risk): kept OpenAPI 3.0 output. springdoc 3.0.3 -> 3.2.1 together with the OpenAPI generator JAR 6.0.1 -> 7.28.0 (`ui/openapitools.json`). Regenerate the client, refresh `ui/api-docs.json`, and decide whether to move from OpenAPI 3.0 to 3.1 output (`springdoc.api-docs.version`). Verify at stage S2 with the OpenAPI contract test and the drift check.
    - **[VERIFIED]** How, batch C (one major per cycle, each with its own commit and verification): Storybook 11 **[Done 2ad5a4a]**; OpenPDF 2 -> 3 **[Done a26a8af]**; dotenv 18 **[Done c18e162]**; Node 24 LTS minimum **[Done 5b7c8b7]**; Node 26 (Active LTS since October 2026) as the minimum is a later decision. Java 25 LTS is optional: decide when Spring Boot recommends it. Verification (2026-12-02): OK. Comment: `SECURITY.md` says `engines` enforces the Node minimum, but npm only warns until batch D adds `engine-strict`.
    - How, batch D (CI and toolchain pins, low risk; Dependabot does not cover them today): add the `github-actions` ecosystem to `.github/dependabot.yml`; the SHA-pinned `actions/checkout` and `actions/cache` are still v4 (latest v7 and v6). Bump the CircleCI `circleci/node@5` orb and pin its executor to Node 24, because `node/default` and the floating `cimg/openjdk:21.0-node` tag do not state a Node version. Enforce the Node 24 minimum with `engine-strict=true` in `ui/.npmrc`: npm only warns on the `engines` field, so CI can pass on an older Node. Add `maven-enforcer-plugin` with `requireMavenVersion` 3.10.2 to match the wrapper; `versions:display-plugin-updates` reports that it is missing. Verify at stage S2 and confirm the Node version in the CircleCI job log.
    - How, cadence: Dependabot patch/minor PRs are merged weekly when CI is green. Batches B and C run as a monthly upgrade session, then a release per the CLAUDE.md release rule. Start each session with `npm outdated` in `ui/` and `./mvnw versions:display-dependency-updates versions:display-plugin-updates -DprocessDependencyManagement=false` in `api/`, and add newly found majors to batch C. Ignore milestone (`-M`) versions in the report. After the session, refresh `docs/trivy-report.txt` and the Sonar metrics of both projects.

74. **[Medium]** Make the FOSSA step of the security scan use one revision.
    - Goal: `scripts/security_scan.sh fossa` tests the revision it analyzed.
    - Clarification: `fossa analyze` and `fossa test` each infer the revision. When HEAD moves between the two calls (another commit during the scan) or the checkout is a detached git worktree, `fossa test` asks for a revision that FOSSA does not have and the step fails with "no readable result". Found while verifying task 73 on 2026-12-02.
    - How: resolve the revision once (`git rev-parse HEAD`) and pass `--revision` to both calls. Verify with a scan from a detached worktree.

75. **[Medium]** Enforce that applied Flyway migrations are immutable.
    - Goal: an edit, rename or delete of an existing `V<n>__` migration fails the gate before it reaches a persistent database.
    - Clarification: CLAUDE.md and ADR-0013 state the rule (task 39). `verify` and CI migrate a fresh database, so Flyway checksum validation never sees an edited migration.
    - How: a CI and `./doctor` check that fails when `git diff` against the last release tag modifies, renames or deletes a file under `api/src/main/resources/db/migration*`; additions pass.

76. **[High]** Seed demo data and add login-and-browse Playwright tests.
    - Goal: a fresh local start shows a populated registry, and the E2E suite proves login and navigation through every main screen.
    - Clarification: the data is synthetic only (task 34 rule): invented names, fictitious national IDs in a valid format, nothing copied from any real system. Volumes: main tables (persons with detail and address, births, marriages, deaths) 2-5 rows each; supporting tables (religion, consent, data-subject request, disclosure, merge) 1-2 rows each. Codelists already come from V6. The seed is not a Flyway migration: migrations run in every profile including `prod` and are immutable (task 39). Task 61 (volume generator) stays separate; this seed is small and fixed.
    - Clarification, MFA switch: MFA does not exist yet (task 7). Login tests must not need a second factor. Task 7 therefore adds one switch, for example `app.security.mfa.enabled`: on by default and in `prod`, off in `local`, `it` and `e2e`. `prod` refuses to start with the switch off (as in task 38). SECURITY.md lists the off state as a demo-mode caveat, and a `TODO:` at the config point names the switch, so it can be turned on later.
    - How: a profile-gated seed initializer (`local | it | e2e`, as `LocalAdminInitializer`), deterministic and idempotent (it skips when persons exist). It writes through the domain services, so audit entries and the hash chain stay valid; no raw SQL inserts. A Playwright spec `test_browse.spec.ts`: log in with `login(page)` as admin and as one restricted role; open the person list, a person detail (detail, address, religion), vital records, GDPR and audit pages; assert seeded rows by stable `id` selectors; wrong password shows the error; logout returns to the login page. Extend `test_authentication.spec.ts` only where it has gaps. Update the E2E convention in CLAUDE.md: the seed is read-only for tests, and tests that change data still create their own rows. Verify at stage S2.

## Task discovery rules

Abstract rules for deriving new tasks from `docs/ARCHITECTURE.md`, the ADRs, and
`SECURITY.md`. Production readiness is usually not "replace X with a more robust
Y" — it is a capability that does not exist yet. A task exists wherever a rule
below finds no answer in the repo.

1. **Claim-enforcer rule.** Every normative claim in architecture docs, ADRs, or
   SECURITY.md ("X is enforced", "never Y", "Z is the only path") must have a
   test or gate that fails when the claim breaks. Unenforced claim -> task.
2. **Deferral-trigger rule.** Every deferred item (`TODO:`, `-- PG-delta:`,
   accepted cut, "future hardening") must name the condition that activates it
   and appear in TASKS.md or `docs/UPGRADE_PLAN.md`. Orphan deferral -> task.
3. **ADR-assumption rule.** Each ADR was decided under constraints (stack
   version, no deployment target, demo scope). When a constraint changes,
   re-validate the decision and its consequences. Stale assumption -> task.
4. **Surface-coverage rule.** Every runtime surface — endpoint, Spring profile,
   scheduled job, error path, script — must be exercised by the harness at least
   once. A profile no test ever boots is an untested surface. Uncovered -> task.
5. **Lifecycle rule.** Every stateful asset (data category, crypto key, session,
   account, audit log, schema) needs a defined full lifecycle: created -> used ->
   rotated/archived -> purged/restored. Missing stage -> task.
6. **Failure-mode rule.** For every dependency (database, disk, clock, session
   store, downstream consumer), the intended behavior when it is unavailable,
   slow, or corrupt must be defined and ideally tested. Undefined -> task.
7. **Human-procedure rule.** Every action a human must perform in production
   (provision a user, rotate a key, restore a backup, handle an incident, meet a
   DSR deadline) needs a written, rehearsable procedure. Missing runbook -> task.
8. **Automation rule.** Every gate that relies on someone remembering to run it
   must also run automatically (CI or schedule). Memory-dependent gate -> task.
9. **Duality rule.** Every control implies a dual: write-audit <-> read-audit,
   backup <-> restore, deploy <-> rollback, provision <-> deprovision,
   lock <-> unlock. Implemented control with a missing dual -> task.
10. **Legal-obligation rule.** For a public-sector registry, every applicable
    obligation (GDPR articles, accessibility act, NIS2, statistical duties) maps
    to an implemented control, a task, or an explicit accepted cut with a
    reason. Unmapped obligation -> task.
