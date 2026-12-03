---
status: accepted
date: 2026-12-02
deciders: Foundation engineering + CTO
---
# Azure as the reference deployment target

Supersedes [ADR-0007](0007-no-supported-deployment.md).

## Context and Problem Statement

ADR-0007 kept the template free of any deployment definition, because a guessed deployment would be copied without a threat model or secret management. The production tasks (TASKS.md 49, 50, 55, 56 and 57) need one concrete target: a secret store, a TLS edge with a WAF, infrastructure as code, a deployment package, and alerts. A fork that hosts elsewhere replaces this ADR with its own.

Which platform does the template use as its reference deployment, and how far does the reference go?

## Decision Drivers

* Security controls are complete and in the correct layer: secrets never in files or Terraform state, traffic only through a protected edge, private database access.
* Managed services over self-operated ones: a template cannot assume an operations team.
* EU data residency for personal data and backups.
* The local loop stays Docker-free ([ADR-0002](0002-minimal-docker-free-stack.md)); the deployment is an add-on, not a prerequisite.

## Considered Options

* **Azure: App Service, PostgreSQL Flexible Server, Key Vault, Front Door Premium with WAF, Application Insights.**
* AWS: Elastic Beanstalk or ECS Fargate, RDS, Secrets Manager, CloudFront with WAF.
* On-premises Kubernetes: Helm, CloudNativePG, HashiCorp Vault, ingress with ModSecurity.

## Decision Outcome

Chosen option: **Azure**. Every control that the production tasks require exists as a managed service: Key Vault with soft delete and purge protection, managed identities, write-only Terraform arguments, Front Door Premium with a managed WAF, App Service deployment slots for swap and rollback, PostgreSQL Flexible Server with private access and point-in-time restore, and Azure Monitor alerts.

### Reference architecture

| Concern | Choice | Task |
| --- | --- | --- |
| Runtime | App Service (Linux, Java 21), one executable JAR with the SPA inside; a `staging` slot for swap deployments | 55, 56 |
| Database | PostgreSQL Flexible Server, private access only (delegated subnet, private DNS zone), PITR backups, geo-redundant backup in the paired EU region | 55, 26 |
| Secrets | Key Vault per environment (RBAC, soft delete, purge protection, private endpoint, no public access); the app reads secrets through Key Vault references with its system-assigned managed identity | 49 |
| Edge | Front Door Premium: HTTPS only, TLS 1.2 minimum, managed certificate, WAF in prevention mode (managed rule set, per-IP rate rule); App Service access restrictions accept only the Front Door service tag with this profile's `X-Azure-FDID` header | 50 |
| Monitoring | Application Insights (Java agent, collects Micrometer metrics in-process), Log Analytics, metric and log alerts to an action group | 57 |
| Admin access | Optional Azure Bastion with a private jumpbox for the rare direct access: Entra ID SSH sign-in for the PostgreSQL admin group (VM user login, no sudo), a break-glass SSH key kept offline, Bastion audit logs in Log Analytics; just-in-time privileged roles (PIM) and break-glass accounts in Entra ID, outside this Terraform | 55 |
| IaC | Terraform in `infra/azure`, remote state per environment, plan and apply behind a two-person review | 55 |

### Scope of the reference

* The repository ships the Terraform, the deployment package, and the deploy and rollback scripts. It never applies them on its own: an operator runs them per the runbook in [`infra/azure/README.md`](../../infra/azure/README.md).
* The application runs on PostgreSQL only after TASKS.md task 6. Until then, the `prod` profile refuses to start ([ADR-0013](0013-postgresql-migration-topology.md), task 38), and a deployment stops at the health check.
* The production activation gate (task 46) still applies before real data: named owner, threat model, data classification, legal review, RPO/RTO.

### Consequences

* Good, because the production controls are concrete, reviewable code instead of a checklist.
* Good, because secrets stay out of the repository, the environment files and the Terraform state.
* Bad, because the reference ties the template to one cloud. A fork on another platform keeps the application and replaces `infra/azure` and this ADR.
* Bad, because Front Door Premium, Bastion and zone-redundant PostgreSQL cost money even when idle. The variables allow cheaper settings for non-production environments.

## More Information

Infrastructure and runbook: [`infra/azure/README.md`](../../infra/azure/README.md). Security controls: [`SECURITY.md`](../../SECURITY.md).
