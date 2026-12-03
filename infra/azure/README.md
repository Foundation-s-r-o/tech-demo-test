# Azure reference deployment

Terraform for the reference deployment of [ADR-0014](../../docs/ADR/0014-azure-reference-deployment.md): App Service (Java 21, staging slot), PostgreSQL Flexible Server with private access, and optional Bastion, in one VNet per environment. The repository never applies this configuration on its own. An operator runs it as described below.

Status: the configuration passes `terraform validate` and the Trivy misconfiguration scan. It has not been applied to a subscription yet. The application runs on PostgreSQL only after TASKS.md task 6; until then the `prod` profile refuses to start, and a deployment stops at the health check.

## Prerequisites

1. An Azure subscription in an EU region, and the production activation gate (TASKS.md task 46) passed for `prod`.
2. Terraform >= 1.11 (`.github/workflows/infra.yml` pins the CI version) and the Azure CLI, logged in with `az login`.
3. An Entra ID group for PostgreSQL administration, assigned through PIM (just-in-time), plus two break-glass accounts that are excluded from conditional access, monitored, and stored offline. These live in Entra ID, outside this configuration.

## Remote state (once per subscription)

Create a storage account for the state by hand, with blob versioning, soft delete, `allowSharedKeyAccess=false`, and access only for the deployment group. Then copy [`environments/backend.hcl.example`](environments/backend.hcl.example) to `environments/<env>.backend.hcl` with one state key per environment.

## Plan and apply (two-person rule)

1. Copy `environments/<env>.tfvars.example` to `environments/<env>.tfvars`. These files hold no secrets, and Git ignores them.
2. Person A opens a pull request with the change. `infra.yml` checks format and validation, and `security.yml` runs the Trivy misconfiguration scan.
3. Person A runs `terraform init -backend-config=environments/<env>.backend.hcl` and `terraform plan -var-file=environments/<env>.tfvars -out=<env>.tfplan`, and attaches the plan output to the pull request.
4. Person B reviews the code and the plan, and approves the pull request. For `prod`, person B is never the author.
5. After the merge, person B runs `terraform apply <env>.tfplan` from the merged commit. A plan older than one day is not applied: plan again.

## Edge

Front Door Premium (`frontdoor.tf`) is the only public entry: HTTP redirects to HTTPS, TLS 1.2 is the minimum, the certificate is managed, and a WAF policy in prevention mode applies the Microsoft default rule set 2.1, the bot manager rule set, and a per-IP rate rule (`waf_rate_limit_per_minute`). App Service admits only the `AzureFrontDoor.Backend` service tag with this profile's `X-Azure-FDID` header; its deployment endpoint (SCM) admits only `deploy_ip_ranges`. The app runs with the profiles `prod,azure`.

For a custom domain, set `public_hostname`, apply, then create the DNS records that `az afd custom-domain show` lists (TXT validation and CNAME to the endpoint).

After every edge change, check the TLS setup from outside: `testssl.sh --severity MEDIUM https://<public host>`. Expect no protocol below TLS 1.2, no weak cipher, and an HSTS header. Run the WAF in `Detection` mode only for a short, documented tuning window.

## Secrets

Key Vault `kv-<prefix>-<env>` holds the application secrets: `national-id-enc-key`, `national-id-hmac-key` (base64, 32 bytes each), `smtp-username`, `smtp-password`. Terraform creates the vault and the access rules but no secret values, so no secret reaches the state. The application reads them through Key Vault references with its managed identity; restart the app after a change.

To set or rotate a secret (the secrets officer group, activated through PIM):

1. Add your public IP as `key_vault_admin_ip_ranges = ["<ip>/32"]` in the tfvars and apply. The vault is otherwise closed to the internet.
2. Write the value from a file, never on the command line. For a new key: `umask 077 && openssl rand -base64 32 > /tmp/secret.txt`, then `az keyvault secret set --vault-name kv-<prefix>-<env> --name <secret-name> --file /tmp/secret.txt`, then `rm -P /tmp/secret.txt` (macOS) or `shred -u /tmp/secret.txt` (Linux).
3. Remove the IP from the tfvars and apply again, so the vault closes.
4. Restart the web app: `az webapp restart -g rg-<prefix>-<env> -n app-<prefix>-<env>`.

Rotation: every secret at least once a year, and at once on a suspected compromise. Rotating `national-id-enc-key` or `national-id-hmac-key` also needs a re-encryption of stored national IDs; that procedure is TASKS.md task 43. The previous version stays in the vault (soft delete, 90 days, purge protection), so a mistake can be rolled back with `az keyvault secret set-attributes` or by restoring the version.

## Monitoring and alerts

`monitoring.tf`: Application Insights (workspace-based) with the Java agent (`ApplicationInsightsAgent_EXTENSION_VERSION=~3`), and a Log Analytics workspace that also receives the diagnostic logs of the web app, PostgreSQL, Key Vault, Front Door with its WAF, and Bastion (session audit, when enabled). Production exposes only `/actuator/health`; the agent reads the Micrometer metrics inside the JVM, so no metrics endpoint is published.

Every alert mails `alert_emails` through one action group:

| Alert | Source | Threshold |
| --- | --- | --- |
| Health check | App Service metric `HealthCheckStatus` | below 100 % |
| 5xx rate | `AppRequests` | above `slo_error_rate_percent` (1 %) in 15 min |
| p95 latency | `AppRequests`, PDF extracts excluded | above `slo_p95_ms` (1000 ms) in 15 min |
| CPU, memory | App Service plan | above 80 %, 85 % |
| Database CPU, storage | PostgreSQL metrics | above 80 % |
| Database availability, failed platform operations | Resource Health | degraded or unavailable |
| Connection pool | `hikaricp.connections.pending` | above 0 |
| Mail | `mail.messages`, outcome `failed` | above 0 |
| Audit chain | `audit.chain.valid` (TASKS.md task 22) | below 1 |

The SLO values are start values from TASKS.md task 60; change them there and here together. After the first deployment, check in Application Insights that the Micrometer metric names match the alert queries (the agent can rename meters), and send one test alert. Request URLs and logs in the workspace contain person UIDs and client addresses: access to the workspace is limited to the operations group, and its retention (`log_retention_days`) follows the log categories of TASKS.md tasks 27 and 47.

## Deploy and rollback

Every release tag produces one package on the GitHub release: `tech-demo-vX.Y.Z.jar` (API and SPA) and `tech-demo-vX.Y.Z.jar.sha256` (`.github/workflows/release.yml`). The same package goes through every environment unchanged.

1. Download both files from the release. Your public IP must be in `deploy_ip_ranges`.
2. `scripts/deploy/deploy.sh <env> tech-demo-vX.Y.Z.jar https://<public host>`: verifies the checksum, deploys to the `staging` slot, waits for its health check, swaps staging and production, and checks production through Front Door.
3. On a failure after the swap: `scripts/deploy/rollback.sh <env> https://<public host>` swaps back. It swaps only when the staging slot holds the previous release that `deploy.sh` recorded after a healthy swap (`ROLLBACK_READY`), and that release is healthy. It refuses after a failed deployment, after the first deployment and after a rollback; then deploy the wanted release package with `deploy.sh`.

The database is never rolled back. A release must work on the schema of the next release (expand, then contract), so that a rollback needs no migration. The scripts document their own options.

## Disaster recovery

Recovery is a cold rebuild: `terraform apply` into an empty resource group or region, then a point-in-time restore of PostgreSQL (`az postgres flexible-server restore`, or `geo-restore` into the paired region), then a deployment of the last release package (TASKS.md task 56). Backups are geo-redundant and kept for `backup_retention_days`. The restore rehearsal belongs to TASKS.md task 26.

## Break-glass access

Bastion (`enable_bastion = true`) with a private jumpbox VM is the only administrative entry into the VNet. Members of the PostgreSQL admin group sign in with Entra ID as ordinary users without sudo (role Virtual Machine User Login): `az network bastion ssh --name bas-<prefix>-<env> -g rg-<prefix>-<env> --target-resource-id <jumpbox id> --auth-type AAD`. The `breakglass` SSH key (`jumpbox_ssh_public_key`) is the only administrator access to the VM, for an Entra ID outage or VM maintenance; keep its private key offline with the break-glass accounts. PostgreSQL administration uses the Entra ID group through PIM. The password administrator `pgadmin` exists because the service requires one; Terraform generates its password per apply as a write-only value, so it is in no file and no state. To rotate it, increase `postgres_admin_password_version` and apply.
