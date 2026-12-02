# Development Guidelines

## Stack & Ground Rules

Stack: **Spring Boot 4 / Java 21 LTS / embedded H2 file-mode / Spring Security session login /
OpenPDF**, with a **React 19 + TypeScript (strict)** SPA. The pinned-version table lives in
[`README.md`](README.md#stack-snapshot); architecture, layout, and data flows in
[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md) — read those rather than restating them here.

**JDK:** `cd api && sdk env` picks up Java 21 from `api/.sdkmanrc`. Leave the global SDKMAN
default alone — the workspace has Java 8/11 projects.

**Fast iteration is paramount.** Keep the local inner loop fast and **flag anything that slows
local development** (Docker requirements, slow tests, heavyweight infra). Speed comes from
removing infra, not from loosening the build gate.

**Build gate is strict:** Checkstyle `failOnViolation=true`; integration tests + JaCoCo on
`verify`. With few tests, the gate is the main safety net — verify before each commit; do not
relax it for speed.

**Non-negotiable conventions:** Flyway owns the schema in **portable ANSI SQL** — datasource and
Hibernate dialect are **profile-driven** (never hardcode `H2Dialect` or vendor-specific
SQL/types). Applied migrations are **immutable**: change the schema with a new `V<n>__` file;
never edit, squash or renumber an existing one, because a changed checksum stops every
persistent database (local H2 file, deployed) from starting. Security is configured completely and **in the correct layer** (CORS in the security
filter chain, ahead of authorization — not the MVC layer). The known **`admin`/`admin`** account
exists only under the `local` / `it` profiles ([`SECURITY.md`](SECURITY.md)).

**Open-work comments:** use the exact `TODO:` prefix for source comments that mark incomplete,
deferred, or intentionally missing behavior. State the goal or missing behavior, not the
implementation steps. Do not leave vague `todo`, `deferred`, `later`, or `not implemented`
comments in source without a corresponding `TODO:` and task-list entry.

## Project Overview

Full-stack Spring Boot + React/TypeScript demo that serves as Foundation's reference template
for new projects. Its business surface is a **civil registry** — a person aggregate with
bitemporal detail/address/religion, append-only vital records (births/marriages/deaths), a GDPR
workflow, a tamper-evident SHA-256 audit hash chain, and six-role session auth — ported from
`db/DESIGN.md` (see [ADR-0011](docs/ADR/0011-civil-registry-schema-port.md)). PostgreSQL-only
mechanisms (RLS, triggers, exclusion constraints) are enforced in the application layer; the
`-- PG-delta:` markers in `V5` and [`db/DESIGN.md` §12](db/DESIGN.md) are the re-hardening path.

**Architecture, repository layout, HTTP surface, and data flows are documented in
[`docs/ARCHITECTURE.md`](docs/ARCHITECTURE.md)** — read it before structural changes instead of
duplicating it here. In short: both backend and frontend are organized **by feature**
(`registry`, `records`, `gdpr`, `auditlog`, `codelist`, `auth` on the backend; matching `pages/`
on the frontend) over a shared `infrastructure` / `common` layer. Load-bearing patterns: clean
layering (controller → API service → domain services + JPA repositories), constructor injection
via Lombok `@RequiredArgsConstructor` with `final` fields, and a type-safe frontend client
generated from the OpenAPI spec (`npm run generate-openapi-services`).

Local run, commands, and the quality/security toolchain live in [`README.md`](README.md) and
[`SECURITY.md`](SECURITY.md); the per-change verification recipe is below. Periodic
documentation cleanup follows [`docs/DOCUMENTATION_HYGIENE.md`](docs/DOCUMENTATION_HYGIENE.md).

## Essential Commands

### Backend (Java/Spring Boot)
- Build: `./mvnw clean install`
- Run tests: `./mvnw test`
- Run single test: `./mvnw -Dtest=TestClass#testMethod test`
- Run integration tests: `./mvnw verify`
- Debug: `./mvnw spring-boot:run -Dspring-boot.run.jvmArguments="-Xdebug -Xrunjdwp:transport=dt_socket,server=y,suspend=n,address=5005"`
- Generate code coverage: `./mvnw jacoco:report`
- Check code style: `./mvnw checkstyle:check`
- Start local application: `./mvnw spring-boot:run -Dspring-boot.run.profiles=local`

### Frontend (React/TypeScript)
- Install: `npm install --legacy-peer-deps`
- Start dev server: `npm start`
- Build: `npm run build`
- Lint: `npm run lint`
- Run E2E tests: `npm run playwright` (Playwright auto-starts **both** app servers via its
  `webServer` config — API on `:8082`, webpack dev server on `:8080`; existing servers are
  never reused. Auth runs as a normal test flow against the managed servers. Test files match
  `test_*.spec.ts`.)
- Run specific test: `npx playwright test tests/path/to/test.spec.ts`
- Generate API client: `npm run generate-openapi-services`

### Project Health & Quality
- **Full harness (stage S5)**: `./doctor` — UI build and lint, `mvnw clean verify`, app and Storybook smoke, the full E2E suite, OpenAPI client drift, and `scripts/security_scan.sh`. Slow; needs ports 8080/8082 free. Test-harness strategy: [`docs/ADR/0010`](docs/ADR/0010-test-harness-playwright-e2e.md).

## Verifying Code Changes

Run each check at the stage where it pays off. CI (S3) repeats the local checks on every push; local runs keep `main` green, because changes go straight to `main`. Fix every error. Flag every warning you leave behind in the summary.

| Stage | When | Run |
| --- | --- | --- |
| S1 Commit | every commit | UI changed: `cd ui && npm run lint`. Backend changed: `cd api && ./mvnw checkstyle:check test`. UI shell, routing, `index.html` or webpack changed: `npm run smoke`. Stories or `.storybook/` changed: `npm run smoke:storybook`. Controller or DTO changed: refresh the OpenAPI contract (see E2E conventions) and run `scripts/check_openapi_drift.sh`. |
| S2 Before push, risky change | > 50 net lines (`git diff --stat` total); auth (`ui/src/common/auth/*`, backend `auth/`); API (`ui/src/api/*`, `ui/src/common/axiosClient.ts`, controllers, DTOs); routing; forms; backend `infrastructure/`; dependency files; PDF output (see "PDF output") | S1 checks, `cd api && ./mvnw clean verify`, and the full E2E suite `cd ui && npx playwright test`. Dependency files changed: `scripts/security_scan.sh pins trivy npm-audit fossa`. More than 50 lines or security-relevant code: `scripts/security_scan.sh semgrep sonar` (after `verify`). |
| S3 Push | automatic | CircleCI: npm audit, lint, build, `mvn verify`, OpenAPI client drift, app and Storybook smoke, full E2E. GitHub Actions: `security.yml` (Semgrep, Python pins, Trivy), FOSSA scan, CodeQL; GitGuardian on PRs. Check the CI result at the end of the task. |
| S4 Weekly | Monday | `security.yml` schedule (adds npm audit) and `dast.yml` (OWASP ZAP scan of the API, advisory). Local launchd job `scripts/weekly_security_scan.sh` runs every step, including FOSSA and SonarQube (install with `scripts/install_weekly_scan.sh`). |
| S5 Release | before every tag | `DOCTOR_DAST=1 ./doctor` (all checks above plus the ZAP scan, `scripts/dast_scan.sh`) and green S3 on the release commit. |

**Notes:**
- `mvnw verify` runs integration tests on in-memory H2 only. A Docker or Testcontainers start is a regression. If `jacoco:check` trips (floor: `jacoco.line-coverage.minimum` in `api/pom.xml`), add tests; do not lower the floor.
- `scripts/security_scan.sh [step ...]` runs `semgrep pins trivy npm-audit fossa sonar`; without arguments it runs all of them. FOSSA and SonarQube need `FOSSA_API_KEY`, `SONAR_TOKEN` and the internal network.
- Refresh `docs/trivy-report.txt` after dependency changes. Neutralise the Docker config first, or a failed DB pull leaves the previous report in place: `export DOCKER_CONFIG=$(mktemp -d) && trivy fs . --scanners vuln --format table --output docs/trivy-report.txt`.

**Act on the outputs:**
- ESLint / tsc / Checkstyle: errors → fix; warnings → flag.
- Trivy, npm audit, FOSSA: CRITICAL/HIGH CVEs → fix (minimal safe bump; see dependency constraints in `../CLAUDE.md`); MEDIUM/LOW → flag. CVEs with no released fix → flag, don't churn.
- Sonar: bugs and vulnerabilities → fix; CRITICAL code smells → fix; lesser smells / hotspots → flag and triage. Dashboards: `http://10.16.35.113:9000/dashboard?id=tech-demo-api` (and `...-ui`).
- Smoke and E2E tests: any failure → fix the underlying error, not the test.

### Playwright smoke tests

Lightweight, **backend-free** tests that catch load/render/runtime-console errors. Run after
major changes.

- **App smoke** (`ui/tests/smoke.spec.ts`, config `playwright.smoke.config.ts`): auto-starts the
  webpack dev server on a dedicated port (`:8090`, no overlay), loads the login shell, asserts
  `#login_username/#login_password/#login_submit` render, types into fields, and **fails on any
  browser console error / page error**. Backend-free — unlike the full E2E suite, smoke does not
  start the API.
- **Storybook smoke** (`ui/tests/smoke.storybook.spec.ts`, config `playwright.storybook.config.ts`):
  auto-starts Storybook on `:6007` (dedicated port — not the interactive `:6006`) and renders the
  `Button` and `Form` stories, failing on console errors.

```bash
cd ui
npm run smoke              # app smoke
npm run smoke:storybook    # storybook smoke
npx playwright install chromium   # one-time, if the browser binary is missing
```

**Reading browser console output:** `ui/tests/console-capture.ts` records all `console`,
`pageerror`, and `requestfailed` events (filtering out dev-server/HMR noise) and writes them to
`docs/smoke-app.log` and `docs/smoke-storybook-*.log` after each run — read these to spot errors.
Console errors and page errors fail the test; warnings are logged but do not fail. The Playwright
HTML report (with trace + screenshots) is at `ui/playwright-report-smoke/` and
`ui/playwright-report-storybook/`; the full E2E report is at `ui/playwright-report/`.

**Screenshots:** all Playwright configs set `screenshot: 'on'` — every test, **passed and
failed**, saves a final-state screenshot and attaches it to the HTML report. Each suite has its
own `outputDir` so runs never wipe each other's images: `ui/test-results/e2e/<test-name>/`
(full E2E), `ui/test-results/smoke/…`, `ui/test-results/storybook/…`. Review them directly on
disk or via the HTML reports. The `*.log` files, `test-results/`, and report dirs are gitignored
(regenerated each run).

### Playwright E2E test conventions

- Specs match `test_*.spec.ts` in `ui/tests/`; shared login flow lives in
  `ui/tests/helpers/auth.ts` — use `login(page)` (defaults to admin; pass a `Credentials`
  object for the seeded `user/user` ROLE_USER account) instead of re-typing the form steps.
- Tests are self-contained: create data through the UI as the `local`-profile admin; the `e2e`
  profile runs on a fresh in-memory H2, so no cleanup/seed fixtures.
- Use stable `id` selectors (`#login_*`, `#PersonEditForm_*`, `#app_header_*`,
  `#error_dialog_close`) — never text or Bootstrap utility classes.
- **OpenAPI contract**: after changing controllers/DTOs, refresh the contract — start the API
  (`local` profile), save `http://localhost:8082/v3/api-docs` over `ui/api-docs.json`, run
  `npm run generate-openapi-services`, and commit both. `test_openapi.spec.ts` (E2E) and the
  doctor drift step fail otherwise. springdoc emits OpenAPI 3.0 (`springdoc.api-docs.version`; the
  reason is in `application.properties`).

### PDF output

Every change that can alter a generated PDF needs a before/after comparison. Triggers: OpenPDF version, `RegistryPersonPdfService` or other PDF code, fonts, the JDK version, and a Spring Boot major. `ui/tests/test_pdf_extract.spec.ts` downloads the person extract and compares its text layout (page size, positions, font sizes, text) with the golden file `ui/tests/golden/person-extract.layout.txt`.

1. Before the change, run `cd ui && npx playwright test test_pdf_extract` on the unchanged code. Copy `ui/test-results/e2e/test_pdf_extract-*/person-extract.pdf` to a scratch location as `before.pdf`.
2. Make the change and run the test again. A pass means the layout is unchanged.
3. On a failure, run `node scripts/compare-pdfs.mjs <before.pdf> <new person-extract.pdf>` in `ui/`, and open both PDFs to check them visually.
4. Only for an intended difference: update the golden with `UPDATE_PDF_GOLDEN=1 npx playwright test test_pdf_extract`, commit it with the change, and name the difference in the commit message.
5. Report the comparison result (identical, or the differences) in the task summary.

## Code Style Guidelines

### Java
- Indentation: tabs (4 spaces width), max line length 120
- Imports: avoid star imports, no unused imports
- Tests: JUnit 5 with given/when/then pattern
- DI: constructor injection with `@RequiredArgsConstructor` and final fields
- SQL: keywords lowercase, explicit column names
- Exceptions: specialized exceptions handled in `ApiExceptionHandler`
- Lombok: use annotations to reduce boilerplate
- JPA: entities extend `IdentifiableEntity<>`, use proper column mappings

### TypeScript/React
- Paths: use aliases (@components, @api, @pages, @common)
- Syntax: single quotes, no semicolons
- Components: functional with hooks, avoid class components
- Types: strong typing with interfaces, avoid `any` type
- Naming: camelCase for variables/methods, PascalCase for types/components
- Props: explicit interfaces with proper naming (ComponentProps)
- Styling: React Bootstrap + SCSS with BEM. **Never hardcode colors in component SCSS** — use
  the Nord theme-token layer (`--fndt-*` CSS custom properties); both light and dark
  (`data-bs-theme`) must render correctly. Icons via the `FndtIcon` wrapper (Heroicons), no icon font
- ESLint: `@typescript-eslint/no-unsafe-argument` enforced as an error

## CI / Workflows

Active workflows (`.github/workflows/`):

| File | Trigger | What it does |
| ---- | ------- | ------------ |
| `fossa.yml` | push/PR on `main` | FOSSA license + vuln scan (scan-only, no test gate) |
| `security.yml` | push/PR on `main`, Monday 05:00 UTC, manual | `scripts/security_scan.sh semgrep pins trivy` (blocking); the schedule adds `npm-audit` |
| `release.yml` | tag `v*.*.*` | Release package (JAR with the SPA, `.sha256`) and notes from `CHANGELOG.md` on the GitHub release |
| `infra.yml` | push/PR on `infra/**` | `terraform fmt` and `validate` of `infra/azure` |
| `dast.yml` | Monday 06:00 UTC, manual | `scripts/dast_scan.sh`: OWASP ZAP scan of the API, report as artifact; advisory until `DAST_STRICT=1` |

GitHub-managed (not in `.github/workflows/`):
- **CodeQL default setup** — runs on push/PR/weekly across `java-kotlin`,
  `javascript-typescript`, `actions`. This is the real CodeQL coverage; do not add a custom
  `code-scan.yml`.
- **Dependabot Updates** — `.github/dependabot.yml` schedules weekly Maven (`/api`) and npm
  (`/ui`) bumps, plus pip (`/db`).

**CircleCI** runs the actual build gate: backend `./mvnw verify` + frontend audit, lint, and build,
plus the `e2e-playwright` job (OpenAPI client drift, app and Storybook smoke, full Playwright E2E suite). Key
notes in `.circleci/config.yml`:
- `cimg/openjdk:21.0` (matches project Java 21 LTS). The `e2e-playwright` job uses
  `cimg/openjdk:21.0-node` (JDK 21 + Node in one image — the E2E webServer boots the API via
  `./mvnw spring-boot:run`) on `resource_class: large`, pre-builds the API so the 180 s webServer
  timeout holds, and stores the Playwright HTML reports + screenshots as build artifacts.
- `override-ci-command: npm ci --legacy-peer-deps --no-audit --no-fund`. `npm ci` works because
  the lockfile carries full entries (resolved + integrity) for **all** `@parcel/watcher` platform
  variants, not just the dev host's `darwin-arm64`. If `npm ci` ever fails on Linux with a missing
  optional-binary error, the lockfile has regressed — regenerate it against the public registry
  rather than switching CI to `npm install`.

All workflows use least-privilege `permissions: contents: read`.

## Releases

Release regularly. One SemVer tag `vMAJOR.MINOR.PATCH` covers the whole product (API + UI). Version rules follow the company SOP [Versioning](https://ecu-fe.foundation.sk/git/Foundation/docs/src/branch/main/sops/Versioning.md). The full release and rollback process is TASKS.md task 29.

**When Claude suggests a release.** At the end of a task, check `git log $(git describe --tags --abbrev=0)..origin/main`. Suggest a release in the "Needs me" block, with the proposed version and a one-line reason, when one of these is true:

| Trigger | Bump (before 1.0.0) | Bump (from 1.0.0) |
| --- | --- | --- |
| Security fixes: CVE bumps, Semgrep/Sonar vulnerability fixes | PATCH, release soon | PATCH, release soon |
| Dependency upgrade cycle, bug fixes | PATCH | PATCH |
| Framework minor/major upgrade, a completed TASKS.md task, new feature | MINOR | MINOR |
| Breaking change: REST/OpenAPI contract, DB schema without backward compatibility, removed config | MINOR | MAJOR |
| No trigger, but unreleased commits on `main` older than 4 weeks | PATCH or MINOR | PATCH or MINOR |

**Release points in a TASKS.md batch.** When a batch works through prioritised tasks, release twice: once after the last **[Critical]** task of the batch is done, and once after the last **[High]** task. Each release follows the table above (usually MINOR) and needs S5 and Jozef's approval of the version like any other.

**Preconditions.** Stage S5 in "Verifying Code Changes" passed.

**Procedure.** Claude makes a release only after Jozef approves the version. A tag push is outward-facing and permanent.

1. In `CHANGELOG.md`, rename `[Unreleased]` to `[X.Y.Z] - <date>` (security fixes and breaking changes first) and commit.
2. Tag the verified commit on `main`: `git tag -a vX.Y.Z -m "vX.Y.Z"`, then `git push origin vX.Y.Z`.
3. `.github/workflows/release.yml` creates the GitHub release with the CHANGELOG section as notes and attaches the release package (`tech-demo-vX.Y.Z.jar` with the SPA) and its `.sha256`. Check that the job is green. Deployment is a separate, manual step: `scripts/deploy/deploy.sh` ([`infra/azure/README.md`](infra/azure/README.md)).

## Dependency / lockfile constraints

1. **`ui/package-lock.json` must stay on `registry.npmjs.org/`.** No `tfs-app1:8080` URLs in
   `resolved` fields — they break Dependabot npm runs (it can't reach the internal feed). Sanity
   check: `grep -c 'tfs-app1' ui/package-lock.json` → must return `0`.
2. **`--legacy-peer-deps` is required** at every npm install: `eslint-plugin-react` 7.x lists
   ESLint <= 9 in peers and conflicts with ESLint 10 (TASKS.md task 35 removes the flag).
3. **Cross-platform `@parcel/watcher` lockfile gotcha.** `sass → @parcel/watcher` ships a
   different native binary per OS/arch. The lockfile must keep full entries for **all** platform
   variants so CircleCI's `npm ci` works on Linux; when regenerating the lockfile, verify with
   `grep -c 'watcher-linux-x64-glibc' ui/package-lock.json` (must be ≥ 1).
4. **Public-only npm registry locally.** If your global `~/.npmrc` points at the internal TFS
   feed, pass `--registry=https://registry.npmjs.org/` explicitly when regenerating the lockfile.
   Don't edit `.npmrc` (other workspace projects need it).

## Security scans

Run `./scripts/security_scan.sh`. The script exports `SEMGREP_SEND_METRICS=off` and passes both
`--metrics off` and `--no-trace` before invoking Semgrep. It also runs Trivy, the npm audit
gate, FOSSA, and SonarQube. FOSSA and SonarQube are mandatory security checks: a missing CLI,
`FOSSA_API_KEY`, `SONAR_TOKEN`, or SonarQube host fails the scan. They block on HIGH/CRITICAL
vulnerabilities (FOSSA) and on any vulnerability (SonarQube); licence-policy findings, hotspots,
and other high-priority issues are warnings for triage. Do not run repository Semgrep checks through an unwrapped command that restores telemetry.

## Security
- No hardcoded credentials or secrets in code.
- Use environment variables for sensitive data.
- Follow OWASP secure coding practices.
- Run FOSSA scans to check dependencies.
- **Vulnerability reporting + demo-mode caveats + supported-versions policy live in
  [`SECURITY.md`](SECURITY.md).** Update SECURITY.md whenever a demo-mode caveat changes (CSRF
  re-enabled, CORS tightened, H2 console removed from `PUBLIC_PATHS`, etc.).

## Agent Autonomy
Claude Code may navigate directories, run builds/tests, install dependencies, run linting and
FOSSA tools, read file contents, and perform system operations in this project without asking for
permission each time:
- Running Maven and npm builds/tests
- Navigating directory structures
- Installing dependencies
- Running linting and formatting tools and FOSSA tools
- Reading file contents (`cat`, `head`, `tail`, etc.)
- Running the `./doctor` health check script
