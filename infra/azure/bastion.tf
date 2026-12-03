# Optional break-glass administrative access (enable_bastion): Bastion plus a private jumpbox.
# Day-to-day work needs none:
# deployments go through the pipeline, and PostgreSQL administration uses Entra ID through PIM.

resource "azurerm_subnet" "bastion" {
  count                = var.enable_bastion ? 1 : 0
  name                 = "AzureBastionSubnet" # name required by Azure
  resource_group_name  = azurerm_resource_group.main.name
  virtual_network_name = azurerm_virtual_network.main.name
  address_prefixes     = [cidrsubnet(var.address_space, 10, 16)]
}

resource "azurerm_public_ip" "bastion" {
  count               = var.enable_bastion ? 1 : 0
  name                = "pip-bastion-${local.name}"
  resource_group_name = azurerm_resource_group.main.name
  location            = azurerm_resource_group.main.location
  allocation_method   = "Static"
  sku                 = "Standard"
  tags                = local.tags
}

resource "azurerm_bastion_host" "main" {
  count               = var.enable_bastion ? 1 : 0
  name                = "bas-${local.name}"
  resource_group_name = azurerm_resource_group.main.name
  location            = azurerm_resource_group.main.location
  sku                 = "Standard"
  tunneling_enabled   = true

  ip_configuration {
    name                 = "bastion"
    subnet_id            = azurerm_subnet.bastion[0].id
    public_ip_address_id = azurerm_public_ip.bastion[0].id
  }

  tags = local.tags
}

# Jumpbox behind Bastion: no public IP; operators sign in with Entra ID (AADSSHLoginForLinux) and
# reach PostgreSQL and Key Vault through the VNet. The PostgreSQL admin group gets the VM user login role
# without sudo; the break-glass key is the only administrator access to the VM.
resource "azurerm_subnet" "admin" {
  count                = var.enable_bastion ? 1 : 0
  name                 = "snet-admin"
  resource_group_name  = azurerm_resource_group.main.name
  virtual_network_name = azurerm_virtual_network.main.name
  address_prefixes     = [cidrsubnet(var.address_space, 8, 5)] # 8,4 holds AzureBastionSubnet (10,16)
}

resource "azurerm_network_interface" "jumpbox" {
  count               = var.enable_bastion ? 1 : 0
  name                = "nic-jump-${local.name}"
  location            = azurerm_resource_group.main.location
  resource_group_name = azurerm_resource_group.main.name

  ip_configuration {
    name                          = "internal"
    subnet_id                     = azurerm_subnet.admin[0].id
    private_ip_address_allocation = "Dynamic"
  }

  tags = local.tags
}

resource "azurerm_linux_virtual_machine" "jumpbox" {
  count                           = var.enable_bastion ? 1 : 0
  name                            = "vm-jump-${local.name}"
  location                        = azurerm_resource_group.main.location
  resource_group_name             = azurerm_resource_group.main.name
  size                            = "Standard_B2s"
  admin_username                  = "breakglass"
  disable_password_authentication = true
  network_interface_ids           = [azurerm_network_interface.jumpbox[0].id]
  patch_mode                      = "AutomaticByPlatform"
  encryption_at_host_enabled      = true

  admin_ssh_key {
    username   = "breakglass"
    public_key = var.jumpbox_ssh_public_key
  }

  identity {
    type = "SystemAssigned"
  }

  os_disk {
    caching              = "ReadWrite"
    storage_account_type = "StandardSSD_LRS"
  }

  source_image_reference {
    publisher = "Canonical"
    offer     = "ubuntu-24_04-lts"
    sku       = "server"
    version   = "latest"
  }

  tags = local.tags

  lifecycle {
    precondition {
      condition     = var.jumpbox_ssh_public_key != ""
      error_message = "enable_bastion needs jumpbox_ssh_public_key (break-glass key)."
    }
  }
}

resource "azurerm_virtual_machine_extension" "jumpbox_entra_login" {
  count                      = var.enable_bastion ? 1 : 0
  name                       = "AADSSHLoginForLinux"
  virtual_machine_id         = azurerm_linux_virtual_machine.jumpbox[0].id
  publisher                  = "Microsoft.Azure.ActiveDirectory"
  type                       = "AADSSHLoginForLinux"
  type_handler_version       = "1.0"
  auto_upgrade_minor_version = true
}

resource "azurerm_role_assignment" "jumpbox_login" {
  count                = var.enable_bastion ? 1 : 0
  scope                = azurerm_linux_virtual_machine.jumpbox[0].id
  role_definition_name = "Virtual Machine User Login"
  principal_id         = var.postgres_entra_admin_object_id
  principal_type       = "Group"
}

# Bastion audit logs record every session (who, when, which target). Entra ID sign-in logs record
# the SSH sign-ins to the jumpbox.
resource "azurerm_monitor_diagnostic_setting" "bastion" {
  count                      = var.enable_bastion ? 1 : 0
  name                       = "to-log-analytics"
  target_resource_id         = azurerm_bastion_host.main[0].id
  log_analytics_workspace_id = azurerm_log_analytics_workspace.main.id
  enabled_log { category = "BastionAuditLogs" }
  enabled_metric { category = "AllMetrics" }
}
