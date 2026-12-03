# Security Policy

## About this repository

`tech-demo-test` is the Foundation s.r.o. reference template for modern backend +
frontend projects. It is a **rolling demo** with regular SemVer releases: there is one
supported branch (`main`), no LTS line, and parts of the stack are deliberately
weakened so the inner loop stays fast (see "Demo-mode caveats" below).

If you are forking this repo as a starting point for a real service, treat every
caveat below as a hardening checklist, not a guideline.

## Reporting a Vulnerability

**Use GitHub's Private Vulnerability Reporting.**

Open the repository's **Security** tab → **Report a vulnerability**. This sends a
private advisory to the maintainers with a built-in discussion thread and CVE
coordination path. Direct link:

[github.com/Foundation-s-r-o/tech-demo-test/security/advisories/new](https://github.com/Foundation-s-r-o/tech-demo-test/security/advisories/new)

Please include, at minimum:

- A short description of the issue and its impact.
- Affected file paths, endpoints, commit SHA, or version.
- Reproduction steps (proof of concept welcome but not required).
- Any suggested remediation if you have one.

**What to expect** (best effort, this is a template repo, not an enterprise product):

- Acknowledgement of receipt within **5 working days**.
- Initial triage (accepted / declined / need-more-info) within **10 working days**.
- For accepted reports, a fix or mitigation merged to `main` as soon as feasible,
  followed by an advisory credit if you wish.

We do not run a bug bounty.

## Supported Versions

Only the current `main` branch is supported.

| Branch / tag | Supported |
| ------------ | --------- |
| `main` (latest) | yes |
| Anything else (older commits, archived branches, forks) | no |

Releases are SemVer tags (`vX.Y.Z`) on `main`, with GitHub release notes; the release rule is in
CLAUDE.md ("Releases"). Security fixes land on `main` and ship in the next patch release; older tags
receive no backports. Downstream projects forked from this template are responsible for their own
version policy and security posture.

## Security tooling in use

| Scanner | Scope | Where it runs | Gate behaviour |
| ------- | ----- | ------------- | -------------- |
| **GitGuardian** | Secrets in commits | GitHub PR check | Blocks PR on detected secrets |
| **Dependabot** | Maven + npm dep bumps | Weekly schedule | Opens PRs; humans review/merge |
| **FOSSA** | Dependency licences + vulns | GitHub Actions `fossa-scan` on push/PR to `main`; `scripts/security_scan.sh` (mandatory) | Local gate blocks HIGH/CRITICAL vulnerabilities; licence-policy findings are advisory and need triage |
| **Checkstyle** | Java style + structure | Maven `validate` phase | Hard gate (`failOnViolation=true`) |
| **JaCoCo** | Java coverage | Maven `verify` phase | Hard gate: merged unit+IT line coverage ≥ 70% (`jacoco.line-coverage.minimum` in `api/pom.xml`; ratchet toward 80%) |
| **ESLint + `tsc --noEmit`** | TypeScript types + style | `npm run lint` (local + CI) | Hard gate on errors |
| **Semgrep** | Security, secrets, OWASP rules | GitHub Actions `security.yml` (push/PR, weekly); `scripts/security_scan.sh` | Blocks on findings; metrics and tracing disabled |
| **Trivy (`fs`)** | OS / dep CVEs: Maven, npm lockfile, pinned Python lockfiles (`db/requirements.txt`) | GitHub Actions `security.yml` (push/PR, weekly); `scripts/security_scan.sh` | HIGH/CRITICAL = 0 maintained on `main`; `security_scan.sh` fails on unpinned Python requirements, which Trivy skips |
| **SonarQube** (internal, `10.16.35.113:9000`) | Static analysis (api + ui) | `scripts/security_scan.sh` (mandatory, internal network) | Blocks on any vulnerability; hotspots and other high-priority issues warn; checked-in issue snapshots are compacted to active critical/high-priority findings |
| **CircleCI** | Backend `mvn verify` + frontend webpack build | On every push | Hard gate |

Notes:

- The Dependabot npm runs require a public-registry lockfile. The `ui/package-lock.json`
  is regenerated against `https://registry.npmjs.org/` (no internal feed URLs in
  `resolved` entries) — keep it that way.
- Current local scan artifacts live under `docs/`: `trivy-report.txt`,
  `sonar-metrics-*.json`, and compact `sonar-issues-*.json`.
- The FOSSA GitHub workflow runs scan-only. The local `security_scan.sh` blocks on
  HIGH/CRITICAL FOSSA vulnerabilities; licence-policy findings stay advisory because
  the policy reports false positives (`facebook-patent-rights-2` on `react-bootstrap`).
  Review them on the FOSSA dashboard.

## Implemented application controls

- CSRF uses a cookie/header token flow; the SPA obtains a token from `/api/auth/csrf`.
- Credentialed CORS accepts only exact origins from `app.security.allowed-origins`.
- Login rotates an existing session ID.
- Only Actuator health is exposed publicly; operational endpoints require authentication and are
  not exposed by the endpoint configuration.
- Business authorization is enforced server-side by controller-level `@PreAuthorize`
  expressions plus service-layer scoping (see the matrix below); `SecurityConfig`
  handles public/infra paths and the authenticated default.
- A Content-Security-Policy is set on API-origin responses, alongside Referrer-Policy,
  Permissions-Policy, and `X-Frame-Options: DENY`.
- Session cookies are HttpOnly with explicit SameSite; the `prod` profile also requires Secure.
- H2 console is disabled in every profile.
- Swagger/OpenAPI are disabled in the `prod` profile.
- Semgrep repository scans use `SEMGREP_SEND_METRICS=off`, `--metrics off`, and `--no-trace`
  through `scripts/security_scan.sh` and `doctor`.
- **Application-layer access control (civil-registry port).** The registry schema's PostgreSQL
  controls — row-level security, DB group roles/grants, audit + no-delete triggers, the pgcrypto
  hash chain, and GiST exclusion / partial-unique constraints — are **not** in the H2 schema; they
  are enforced in the application layer instead (Spring Security `@PreAuthorize`, service-layer
  office scoping, `BitemporalGuard`, `AuditService` hash chain, `PersonMergeService`). A non-app
  database client therefore bypasses scoping and tamper-evidence. Re-add the in-DB controls on the
  PostgreSQL switch — see the **PostgreSQL re-hardening delta** in [`db/DESIGN.md`](db/DESIGN.md).
- **Audit trail: fail closed, tamper-evident, not tamper-resistant.** Each audit entry hashes the full event: table, action, entity ID, actor, role, client address, request ID, legal basis, old and new row, and time (payload version 2; entries from before V9 keep version 1). A write audit joins the business transaction, so a failed audit write rolls the change back. A read-access entry commits in its own transaction before the data is returned; if it fails, the read fails without data. Limit: `verifyChain` detects an edit, insert or delete of single rows, but a database writer can recompute the whole chain and its head. Production closes this gap with external anchoring: publish the chain-head hash at a fixed interval to a store that the database writer cannot change (WORM object storage or a separate signed log), and compare the head with the latest anchor during verification (TASKS.md task 22).
- **TLS boundary and client address.** Behind the Azure edge, the `azure` profile (with `prod`) trusts `X-Forwarded-Proto` and Front Door's `X-Azure-ClientIP`, so HSTS (one year, subdomains) applies and the rate limits and audit entries see the real client. This trust is safe only because App Service admits nothing but this Front Door profile (service tag and `X-Azure-FDID`); never activate `azure` on a directly reachable host. Tests: `SecurityHeadersIT`, `EdgeClientAddressIT`.
- **Dynamic testing.** `AuthorizationMatrixIT` (part of `mvnw verify`) sweeps every endpoint with every role and an anonymous caller. `scripts/dast_scan.sh` runs an unauthenticated OWASP ZAP scan (OpenAPI import, passive and active scan) against the API: weekly in `dast.yml`, and in `DOCTOR_DAST=1 ./doctor` before a release. It is advisory until the baseline is triaged; `DAST_STRICT=1` blocks on HIGH alerts. Not covered yet: an authenticated ZAP scan, the SPA, and `testssl.sh` against a deployed TLS endpoint (task 50).
- **Request correlation and logs.** `TraceContextFilter` gives every request a W3C trace ID; it appears in every log line, in the `traceparent` response header, in the error dialog, and as the request ID of audit entries. Under `prod` the logs are ECS JSON on stdout. The MDC also holds the client address, which is personal data: the log retention and access rules for it belong to TASKS.md tasks 27 and 47.
- **Outbound mail.** `MailService` sends over SMTP submission port 587 with mandatory STARTTLS and SMTP AUTH; credentials come from `SPRING_MAIL_USERNAME` / `SPRING_MAIL_PASSWORD` (the secret store in production, TASKS.md task 49), the sender from `APP_MAIL_FROM`. `OutboundMail` rejects header injection (a line break in the subject, more than one recipient, an invalid address). Logs never contain the recipient or the text. Every deployed sender domain needs SPF, DKIM and DMARC (`p=quarantine` or stricter) before the first production mail, so that receivers can reject forged mail from the domain.
- **National-id encryption keys.** The national identifier is stored AES-256-GCM-encrypted with a
  keyed HMAC for lookup (`NationalIdCryptoService`). Keys are read from configuration
  (`registry.crypto.national-id.enc-key` / `.hmac-key`); **fixed dev keys ship only with the
  `local`/`it`/`e2e` profiles** (in the profile property files). In every other profile a blank key
  fails fast at startup — production must supply real keys via environment/secret manager.

### Authorization matrix

`AuthorizationMatrixIT` checks this table against the code: it calls every endpoint as every role and as an anonymous caller, and it fails on a new endpoint without an entry. Change the table and the test together.

Registry authorization is enforced **server-side per operation** by method-level `@PreAuthorize`
on the controllers (mirroring the contract's `x-required-roles`), plus service-layer office scoping
for clerks; `SecurityConfig` handles only the public paths, `/actuator/**` (SUPERVISOR), and the
"authenticated" default. The frontend mirrors this only for UX and is never the enforcement point.
Authorities are `ROLE_<name>` for the six registry roles.

| Area | Endpoints | Roles |
| ---- | --------- | ----- |
| Persons (write, extract) | `POST /api/persons`, `…/details`, `…/addresses`, `…/religion`; `GET /api/persons/{uid}/pdf` | CLERK, SUPERVISOR |
| Persons (read) | `GET /api/persons`, `/{uid}`, `…/details/addresses/religion` | CLERK, SUPERVISOR, DPO_OFFICER |
| Vital records (register) | `POST /api/{births,marriages,deaths}` | CLERK (own office), SUPERVISOR |
| Vital records (amend) | `POST /api/{…}/{id}/amendments` (reason mandatory) | SUPERVISOR |
| Vital records (read) | `GET /api/{births,marriages,deaths}/{id}` | CLERK (own office), SUPERVISOR, DPO_OFFICER |
| Death medical (Art. 9) | `POST/GET /api/deaths/{id}/medical` | CLERK, SUPERVISOR, DPO_OFFICER (read) |
| GDPR workflow | `/api/gdpr/requests`, `/disclosures`, `/persons/{uid}/export` | DPO_OFFICER |
| Consents | `/api/gdpr/consents`, `…/withdrawal` | CLERK, SUPERVISOR, DPO_OFFICER |
| Audit trail | `/api/audit/events`, `/access-log`, `/chain/verification` | DPO_OFFICER, SECURITY_AUDITOR |
| Codelists | `GET /api/codelists`, `…/items` | any authenticated |
| Agency (minimal view) | `GET /api/agency/persons/{uid}` | AGENCY_READER (current-state projection only — no Art. 9 data, history, or vital records) |
| Citizen portal | `GET /api/me`, `/me/access-log` | CITIZEN (own data, portal-eligible) |
| Password reset | `POST /api/auth/password-reset/request`, `…/confirm` | public (CSRF token required, rate-limited) |
| Health | `GET /actuator/health` | public |

Personal-data reads additionally require an `X-Access-Purpose` header (missing → 400 problem+json)
and are recorded in the read-access log. Clerks are scoped to their own registry office for vital
records; supervisors work nationwide.

Authentication failures are recorded to `AUDIT.SECURITY_EVENT` by `SecurityEventListener`
(event type `login_failure`, attempted username + source address, **no password or other PII** —
NIS2 monitoring story). The write is best-effort: a failure to persist the security event is logged
and swallowed so it can never change the authentication outcome.

### Password reset and password policy

Self-service reset by email link (`PasswordResetService`, `PasswordResetController`):

- The link carries a 256-bit random token in the URL fragment (`/reset-password#token=…`), so the token never reaches server logs or the `Referer` header; the page removes it from the address bar. The database stores only its SHA-256 hash. A token is single use, expires after 30 minutes (`app.password-reset.ttl`), and a new request invalidates the older unused tokens of the account.
- `request` answers 202 for every well-formed request, so the answer never tells whether an address has an account. Invalid, used and expired tokens get the same 400 answer.
- Limits per application instance: a source address may request 5 links and try 10 confirmations per 15 minutes (then 429 with `Retry-After`); an account receives at most 3 links per hour, silently. Clustered limits and login throttling belong to TASKS.md tasks 2 and 44.
- A successful reset expires every session of the account (`SessionRegistry`, in memory, one instance).
- Events go to `AUDIT.SECURITY_EVENT`: `password_reset_requested`, `password_reset`, `rate_limited`. The actor is a username or empty, never an address or a token.
- `APP_PUBLIC_URL` (the HTTPS origin of the SPA) is required under `prod`; the link is built from it.

Password policy (`PasswordPolicy`; it applies to every password a user sets): at least 12 characters and at most 72 bytes in UTF-8 (the BCrypt input limit; a character with diacritics takes two bytes); at least three of lower case, upper case, digits and other characters; the username must not occur in it; it must not be on the common-password block list; it must differ from the current and the four previous passwords (`PASSWORD_HISTORY`). The seeded demo accounts below predate the policy and do not meet it.

## Local test accounts and production provisioning

Seven demo accounts are seeded **only** under the `local` / `it` profiles (`LocalAdminInitializer`),
one per role plus one for the password reset test, and are strictly local test data. Each has the
address `<username>@example.org`:

| Account | Role | Note |
| ------- | ---- | ---- |
| `admin/admin` | SUPERVISOR | central authority |
| `user/user` | CLERK | scoped to Bratislava office `2957` |
| `dpo/dpo` | DPO_OFFICER | GDPR workflow |
| `auditor/auditor` | SECURITY_AUDITOR | audit/security logs |
| `agency/agency` | AGENCY_READER | minimal current-state view |
| `citizen/citizen` | CITIZEN | linked to a seeded portal-eligible person |
| `pwreset/pwreset` | AGENCY_READER | only for the password reset E2E test, which changes its password |

Migration `V4` deletes the historical migration seed from every database; `LocalAdminInitializer`
recreates these accounts only when the `local` or `it` profile is explicitly active. Never activate
`local` in a deployed environment.

For production, enable **MFA using Spring Security 7's built-in support** (one-time tokens,
WebAuthn / passkeys, TOTP — no external identity provider required). An external IdP
(Keycloak/OIDC) is optional, for SSO, federation, and centralized user lifecycle. If
database-backed login must be used temporarily:

1. Generate a unique random password in the deployment secret manager.
2. Run a one-time, access-controlled provisioning job inside the trusted environment.
3. Hash the password with BCrypt (cost 12 or higher) inside that job and insert the administrator;
   do not pass the plaintext through an image build argument, migration, repository file, or log.
4. Disable or remove the provisioning job after success and require password rotation plus MFA
   (native Spring Security 7 MFA, or at the external IdP if one is adopted) as soon as feasible.
5. Start with the `prod` profile and set `APP_ALLOWED_ORIGINS` to exact HTTPS origins, plus `APP_DATASOURCE_URL`, `APP_DATASOURCE_USERNAME` and `APP_DATASOURCE_PASSWORD`. Until the PostgreSQL profile exists (TASKS.md task 6), `prod` refuses to start: it rejects the embedded H2 database and blank datasource credentials.

The repository intentionally does not provide a generic production bootstrap script because such
a script would become a reusable privileged credential path without a defined deployment platform.

## Stack baseline

| Layer | Version | Notes |
| ----- | ------- | ----- |
| Java | **21 LTS** | Pinned in `api/.sdkmanrc`; Boot 4 also builds on 25 |
| Spring Boot | **4.x** | Exact version in `api/pom.xml`. Minor upgrades are allowed after the full verification suite passes |
| Spring Security | session login + BCrypt + CSRF | Local test user only under `local` / `it` |
| Hibernate ORM | 7.x | naming strategy: `PhysicalNamingStrategyStandardImpl` (portable) |
| Jackson | **3.x** (`tools.jackson`) | Boot 4 default |
| Flyway | portable ANSI SQL migrations | H2 today, PostgreSQL tomorrow |
| H2 | file-mode (`./data/`, gitignored) | local development DB |
| React | **19.2.x** | classic JSX transform |
| Node | **LTS** | minimum declared in `ui/package.json` `engines` (npm only warns; TASKS.md task 73 batch D adds `engine-strict`) |
| Bundler | webpack 5 | sass-loader 17, modern Sass API |

## Known residual gaps

This is the implementation plan for real security gaps in the current template.
Closed historical findings are not kept here.

| Priority | Gap | Goal |
| --- | --- | --- |
| 1 | **Login throttling** | Add per-account and per-source protection before exposing login beyond local/demo use. |
| 2 | **Role E2E depth** | Keep server-side authorization covered by meaningful positive and negative Playwright tests for every seeded role. |
| 3 | **Observability verification** | Ensure the test harness names and verifies the supported observability endpoints so endpoint exposure does not drift silently. |

Current hard gates already cover Checkstyle, backend coverage, ESLint/TypeScript,
CircleCI, Trivy HIGH/CRITICAL findings, and GitGuardian secret detection. Keep
those as running configuration, not duplicated status history in this file.

## Future hardening (deferred — see `docs/UPGRADE_PLAN.md`)

These items are required before a fork becomes a production service. They are
deferred for this demo/template until a deployment target exists.

| Work | Goal |
| --- | --- |
| MFA / stronger identity | Add Spring Security MFA or an external IdP before real users rely on the service. |
| PostgreSQL | Add a production database profile and restore database-native controls that H2 cannot enforce ([ADR-0013](docs/ADR/0013-postgresql-migration-topology.md)). Until then the `prod` profile fails at startup. |
| Secret management | Reference implementation: Key Vault per environment with managed-identity access ([`infra/azure/README.md`](infra/azure/README.md), "Secrets"). Not applied yet. |
| TLS termination | Reference implementation: Front Door Premium with TLS 1.2+, HTTPS redirect, WAF in prevention mode, and an app that accepts only that edge ([`infra/azure/README.md`](infra/azure/README.md), "Edge"). Not applied yet. |
| Full observability | Add OTel/Prometheus/Loki/Grafana only when those assets are supported runtime, not local demo weight. |
| Coverage ratchet | Raise `jacoco.line-coverage.minimum` toward the Sonar target as the business surface grows. |

## Out of scope for this repo

- Anything in `node_modules/` or `~/.m2/repository/` — those are caches, not source.
- Forks and downstream uses of this template — their security is their own.
- Local developer machines (shell snapshots, `~/.zshrc` exports, IDE plugins).
