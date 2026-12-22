# Changelog

All notable changes per release. Format: [Keep a Changelog](https://keepachangelog.com/en/1.1.0/), versions: [SemVer](https://semver.org/). Security fixes and breaking changes come first in each section. The release workflow (`.github/workflows/release.yml`) uses the section of the tagged version as the release notes.

## [Unreleased]

## [0.3.2] - 2026-12-22

### Security

- Spring Boot 4.2.1 brings Tomcat 11.0.30, which fixes CVE-2026-118028 (critical, RewriteValve; the application does not configure that valve).

### Fixed

- The request type field on the GDPR page has a label for screen readers.

### Changed

- Dependency updates: springdoc 3.3.0, GreenMail 2.1.18 (tests), idna 3.22 (`db/`), Maven 3.10.3 (wrapper).
- Tests: death and marriage amendments, the consent list, UI flows for marriages, deaths and consents, and accessibility checks for the records, GDPR and audit pages.

## [0.3.1] - 2026-12-03

### Security

- A religion read logs the Art. 9 legal basis of the returned rows in the access log instead of the default basis (task 37).
- Passwords are limited to 72 UTF-8 bytes (the BCrypt input limit); a longer password ended the reset with 500. A reset token is spent with a conditional update, so two concurrent requests cannot both use it. An invalid stored address no longer reveals the account through a 500 (task 52).
- Jumpbox sign-in without sudo (Virtual Machine User Login); Bastion audit logs go to Log Analytics (task 55).

### Fixed

- The admin subnet no longer overlaps the Bastion subnet, so `terraform apply` with `enable_bastion = true` succeeds (task 55).
- `rollback.sh` swaps only a healthy previous release that `deploy.sh` recorded; it refuses after a failed deploy, a first deploy or a second rollback (task 56).

## [0.3.0] - 2026-12-02

### Security

- Audit chain covers the full event (actor, role, client address, request ID, legal basis, entity ID); audit writes fail closed with the business change, read-access entries commit in their own transaction (TASKS.md task 37).
- Password reset by email link with hashed single-use tokens, a written password policy with history, and per-source and per-account limits (task 52).
- The `prod` profile refuses to start without an external datasource (task 38).
- Request correlation with W3C `traceparent`; ECS JSON logs under `prod` (task 53).
- Authorization-matrix sweep test and a weekly OWASP ZAP scan; the CSRF cookie now has `SameSite=Lax` (task 54).
- HSTS header; Azure edge with WAF and TLS 1.2+ (task 50); Key Vault secret management (task 49).
- The OWASP ZAP report is a CI artifact and no longer committed (it broke the Semgrep gate).

### Added

- Outbound mail (task 51).
- Azure reference deployment in `infra/azure` (ADR-0014, tasks 49, 50, 55).
- Release package: one JAR with the SPA, checksum, deploy and rollback scripts (task 56).

### Changed

- `db/openapi.yaml` is a design reference; the springdoc output is the only API contract (task 36).
- Database migrations V9 (audit payload) and V10 (password reset, security event vocabulary).

## [0.2.0] - 2026-12-02

### Security

- Semgrep, the Python pin guard and Trivy block in GitHub Actions on every push; weekly npm audit, FOSSA and SonarQube.

### Changed

- Node 24 LTS is the minimum (breaking for older Node).
- Maven 3.10.2, springdoc 3.2.1 with OpenAPI generator 7.28.0, OpenPDF 3.0.7 (layout unchanged, PDF 2.0), Storybook 11, dotenv 18.

### Added

- Golden-layout E2E test for the person extract PDF and a before/after comparison script.

## [0.1.0] - 2026-12-01

- First release of the template.
