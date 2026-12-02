variable "subscription_id" {
  description = "Azure subscription that holds the environment."
  type        = string
}

variable "environment" {
  description = "Environment name: test, uat or prod (docs: infra/azure/README.md)."
  type        = string
  validation {
    condition     = contains(["test", "uat", "prod"], var.environment)
    error_message = "environment must be test, uat or prod."
  }
}

variable "location" {
  description = "Azure region. Personal data stays in the EU."
  type        = string
  default     = "westeurope"
  validation {
    condition     = contains(["westeurope", "northeurope", "germanywestcentral", "swedencentral", "francecentral"], var.location)
    error_message = "location must be an EU region."
  }
}

variable "name_prefix" {
  description = "Short prefix for resource names (lower case letters and digits)."
  type        = string
  default     = "techdemo"
  validation {
    condition     = can(regex("^[a-z][a-z0-9]{2,11}$", var.name_prefix))
    error_message = "name_prefix must be 3-12 lower-case letters or digits."
  }
}

variable "address_space" {
  description = "Address space of the environment VNet."
  type        = string
  default     = "10.40.0.0/16"
}

variable "app_sku" {
  description = "App Service plan SKU. Deployment slots need Standard or higher."
  type        = string
  default     = "P1v3"
}

variable "postgres_sku" {
  description = "PostgreSQL Flexible Server SKU."
  type        = string
  default     = "GP_Standard_D2ds_v5"
}

variable "postgres_storage_mb" {
  description = "PostgreSQL storage in MB."
  type        = number
  default     = 65536
}

variable "postgres_ha" {
  description = "Zone-redundant high availability for PostgreSQL (recommended for prod)."
  type        = bool
  default     = false
}

variable "postgres_admin_password_version" {
  description = "Increase by one to rotate the PostgreSQL administrator password (write-only argument)."
  type        = number
  default     = 1
}

variable "backup_retention_days" {
  description = "PostgreSQL point-in-time restore window in days (7-35)."
  type        = number
  default     = 35
}

variable "enable_bastion" {
  description = "Deploy Azure Bastion for break-glass administrative access."
  type        = bool
  default     = false
}

variable "public_hostname" {
  description = "Custom HTTPS host name of the application at the edge (for example registry.example.sk); empty uses the Front Door endpoint host."
  type        = string
  default     = ""
}

variable "alert_emails" {
  description = "Recipients of operational alerts."
  type        = list(string)
}

variable "waf_rate_limit_per_minute" {
  description = "WAF rate rule: requests per client IP and minute before the edge blocks it."
  type        = number
  default     = 300
}

variable "tags" {
  description = "Tags on every resource."
  type        = map(string)
  default     = {}
}

variable "postgres_entra_admin_object_id" {
  description = "Object ID of the Entra ID group that administers PostgreSQL (break-glass through PIM)."
  type        = string
}

variable "postgres_entra_admin_name" {
  description = "Display name of that Entra ID group."
  type        = string
}

variable "secrets_officer_object_id" {
  description = "Object ID of the Entra ID group that may set Key Vault secrets (eligible through PIM)."
  type        = string
}

variable "smtp_host" {
  description = "SMTP submission host for outbound mail (port 587, STARTTLS); empty disables mail."
  type        = string
  default     = ""
}

variable "mail_from" {
  description = "Sender address of outbound mail; its domain needs SPF, DKIM and DMARC."
  type        = string
  default     = ""
}

variable "key_vault_admin_ip_ranges" {
  description = "Temporary public IP ranges (CIDR) for an operator who sets secrets; keep empty outside that window."
  type        = list(string)
  default     = []
}

variable "deploy_ip_ranges" {
  description = "Public IP ranges (CIDR) allowed to reach the deployment endpoint (SCM) of the web app, for example the release runner."
  type        = list(string)
  default     = []
}

variable "jumpbox_ssh_public_key" {
  description = "Break-glass SSH public key of the jumpbox (Entra ID login is the normal path); used only with enable_bastion."
  type        = string
  default     = ""
}

variable "slo_p95_ms" {
  description = "Alert when the p95 response time of normal requests exceeds this (SLO start value, TASKS.md task 60)."
  type        = number
  default     = 1000
}

variable "slo_error_rate_percent" {
  description = "Alert when the share of 5xx responses exceeds this percentage over 15 minutes."
  type        = number
  default     = 1
}

variable "log_retention_days" {
  description = "Retention of the Log Analytics workspace (operational logs, TASKS.md task 27)."
  type        = number
  default     = 30
}
