# Secret store per environment (TASKS.md task 49). RBAC only, soft delete and purge protection,
# reachable only through a private endpoint. The application reads secrets through App Service
# Key Vault references with its system-assigned managed identity: no static credential exists.
#
# Terraform creates no secret values, so that no secret reaches the state. An operator sets them
# with the runbook commands in README.md ("Secrets"). Secret names are fixed here.

locals {
  secret_names = {
    national_id_enc_key  = "national-id-enc-key"
    national_id_hmac_key = "national-id-hmac-key"
    smtp_username        = "smtp-username"
    smtp_password        = "smtp-password"
  }
  key_vault_name = "kv-${local.name}"

  # App settings that the platform resolves from Key Vault at start. Spring reads them as
  # environment variables (relaxed binding of registry.crypto.national-id.* and spring.mail.*).
  secret_app_settings = {
    REGISTRY_CRYPTO_NATIONALID_ENCKEY  = "@Microsoft.KeyVault(VaultName=${local.key_vault_name};SecretName=${local.secret_names.national_id_enc_key})"
    REGISTRY_CRYPTO_NATIONALID_HMACKEY = "@Microsoft.KeyVault(VaultName=${local.key_vault_name};SecretName=${local.secret_names.national_id_hmac_key})"
    SPRING_MAIL_USERNAME               = "@Microsoft.KeyVault(VaultName=${local.key_vault_name};SecretName=${local.secret_names.smtp_username})"
    SPRING_MAIL_PASSWORD               = "@Microsoft.KeyVault(VaultName=${local.key_vault_name};SecretName=${local.secret_names.smtp_password})"
  }
}

resource "azurerm_key_vault" "main" {
  name                       = local.key_vault_name
  location                   = azurerm_resource_group.main.location
  resource_group_name        = azurerm_resource_group.main.name
  tenant_id                  = data.azurerm_client_config.current.tenant_id
  sku_name                   = "standard"
  rbac_authorization_enabled = true
  purge_protection_enabled   = true
  soft_delete_retention_days = 90
  # Closed by default. The runbook opens it for one operator IP while secrets are set, then closes it.
  public_network_access_enabled = length(var.key_vault_admin_ip_ranges) > 0

  network_acls {
    default_action = "Deny"
    bypass         = "None"
    ip_rules       = var.key_vault_admin_ip_ranges
  }

  tags = local.tags
}

resource "azurerm_private_dns_zone" "key_vault" {
  name                = "privatelink.vaultcore.azure.net"
  resource_group_name = azurerm_resource_group.main.name
  tags                = local.tags
}

resource "azurerm_private_dns_zone_virtual_network_link" "key_vault" {
  name                  = "kv-${local.name}"
  resource_group_name   = azurerm_resource_group.main.name
  private_dns_zone_name = azurerm_private_dns_zone.key_vault.name
  virtual_network_id    = azurerm_virtual_network.main.id
  tags                  = local.tags
}

resource "azurerm_private_endpoint" "key_vault" {
  name                = "pe-kv-${local.name}"
  location            = azurerm_resource_group.main.location
  resource_group_name = azurerm_resource_group.main.name
  subnet_id           = azurerm_subnet.private_endpoints.id

  private_service_connection {
    name                           = "kv-${local.name}"
    private_connection_resource_id = azurerm_key_vault.main.id
    subresource_names              = ["vault"]
    is_manual_connection           = false
  }

  private_dns_zone_group {
    name                 = "key-vault"
    private_dns_zone_ids = [azurerm_private_dns_zone.key_vault.id]
  }

  tags = local.tags
}

# Read access for the application and its staging slot (separate managed identities).
resource "azurerm_role_assignment" "app_secrets_user" {
  for_each = {
    production = azurerm_linux_web_app.main.identity[0].principal_id
    staging    = azurerm_linux_web_app_slot.staging.identity[0].principal_id
  }
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Secrets User"
  principal_id         = each.value
  principal_type       = "ServicePrincipal"
}

# Write access only for the secrets officer group (activated just in time through PIM).
resource "azurerm_role_assignment" "secrets_officer" {
  scope                = azurerm_key_vault.main.id
  role_definition_name = "Key Vault Secrets Officer"
  principal_id         = var.secrets_officer_object_id
  principal_type       = "Group"
}
