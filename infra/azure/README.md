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

## Disaster recovery

Recovery is a cold rebuild: `terraform apply` into an empty resource group or region, then a point-in-time restore of PostgreSQL (`az postgres flexible-server restore`, or `geo-restore` into the paired region), then a deployment of the last release package (TASKS.md task 56). Backups are geo-redundant and kept for `backup_retention_days`. The restore rehearsal belongs to TASKS.md task 26.

## Break-glass access

Bastion (`enable_bastion = true`) is the only administrative entry into the VNet. PostgreSQL administration uses the Entra ID group through PIM. The password administrator `pgadmin` exists because the service requires one; Terraform generates its password per apply as a write-only value, so it is in no file and no state. To rotate it, increase `postgres_admin_password_version` and apply.
