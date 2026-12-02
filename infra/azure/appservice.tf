# App Service: one executable JAR (API + SPA, TASKS.md task 56) on Java 21, with a staging slot for
# swap deployments. Outbound traffic goes through the VNet; nothing is reachable over FTP.

resource "azurerm_service_plan" "main" {
  name                = "asp-${local.name}"
  resource_group_name = azurerm_resource_group.main.name
  location            = azurerm_resource_group.main.location
  os_type             = "Linux"
  sku_name            = var.app_sku
  tags                = local.tags
}

locals {
  app_settings = {
    # azure: trust the client address that Front Door sends (application-azure.properties).
    SPRING_PROFILES_ACTIVE              = "prod,azure"
    APP_PUBLIC_URL                      = "https://${local.public_host}"
    APP_ALLOWED_ORIGINS                 = "https://${local.public_host}"
    JAVA_OPTS                           = "-XX:MaxRAMPercentage=75"
    WEBSITES_CONTAINER_START_TIME_LIMIT = "300"
    SPRING_MAIL_HOST                    = var.smtp_host
    APP_MAIL_FROM                       = var.mail_from
    # Passwordless PostgreSQL with the managed identity; the PostgreSQL profile (TASKS.md task 6)
    # adds the Azure identity JDBC plugin. Until then the prod profile refuses to start.
    APP_DATASOURCE_URL      = "jdbc:postgresql://${azurerm_postgresql_flexible_server.main.fqdn}:5432/registry?sslmode=verify-full"
    APP_DATASOURCE_USERNAME = "app-${local.name}"
  }
  public_host = var.public_hostname != "" ? var.public_hostname : azurerm_cdn_frontdoor_endpoint.main.host_name
}

resource "azurerm_linux_web_app" "main" {
  name                                           = "app-${local.name}"
  resource_group_name                            = azurerm_resource_group.main.name
  location                                       = azurerm_resource_group.main.location
  service_plan_id                                = azurerm_service_plan.main.id
  https_only                                     = true
  virtual_network_subnet_id                      = azurerm_subnet.app.id
  client_affinity_enabled                        = true # session login: one browser session stays on one instance
  ftp_publish_basic_authentication_enabled       = false
  webdeploy_publish_basic_authentication_enabled = false

  identity {
    type = "SystemAssigned"
  }

  site_config {
    always_on                         = true
    minimum_tls_version               = "1.2"
    ftps_state                        = "Disabled"
    http2_enabled                     = true
    vnet_route_all_enabled            = true
    health_check_path                 = "/actuator/health"
    health_check_eviction_time_in_min = 5

    # Only this Front Door profile reaches the app (task 50): the service tag alone would admit
    # every Front Door customer, so the X-Azure-FDID header pins it to this profile.
    ip_restriction_default_action = "Deny"
    ip_restriction {
      name        = "front-door"
      priority    = 100
      action      = "Allow"
      service_tag = "AzureFrontDoor.Backend"
      headers {
        x_azure_fdid = [azurerm_cdn_frontdoor_profile.main.resource_guid]
      }
    }

    # The deployment endpoint (SCM) is closed except for the release runner ranges.
    scm_ip_restriction_default_action = "Deny"
    dynamic "scm_ip_restriction" {
      for_each = var.deploy_ip_ranges
      content {
        name       = "deploy-${scm_ip_restriction.key}"
        priority   = 100 + scm_ip_restriction.key
        action     = "Allow"
        ip_address = scm_ip_restriction.value
      }
    }

    application_stack {
      java_server         = "JAVA"
      java_server_version = "21"
      java_version        = "21"
    }
  }

  app_settings = merge(local.app_settings, local.secret_app_settings, local.monitoring_app_settings)

  logs {
    detailed_error_messages = false
    failed_request_tracing  = false
    http_logs {
      file_system {
        retention_in_days = 7
        retention_in_mb   = 35
      }
    }
  }

  tags = local.tags
}

resource "azurerm_linux_web_app_slot" "staging" {
  name                                           = "staging"
  app_service_id                                 = azurerm_linux_web_app.main.id
  https_only                                     = true
  virtual_network_subnet_id                      = azurerm_subnet.app.id
  client_affinity_enabled                        = true
  ftp_publish_basic_authentication_enabled       = false
  webdeploy_publish_basic_authentication_enabled = false

  identity {
    type = "SystemAssigned"
  }

  site_config {
    always_on                         = true
    minimum_tls_version               = "1.2"
    ftps_state                        = "Disabled"
    http2_enabled                     = true
    vnet_route_all_enabled            = true
    health_check_path                 = "/actuator/health"
    health_check_eviction_time_in_min = 5

    # Only this Front Door profile reaches the app (task 50): the service tag alone would admit
    # every Front Door customer, so the X-Azure-FDID header pins it to this profile.
    ip_restriction_default_action = "Deny"
    ip_restriction {
      name        = "front-door"
      priority    = 100
      action      = "Allow"
      service_tag = "AzureFrontDoor.Backend"
      headers {
        x_azure_fdid = [azurerm_cdn_frontdoor_profile.main.resource_guid]
      }
    }

    # The staging slot also admits the release runner, so that deploy.sh can check its health
    # before the swap. IP restrictions are slot settings: they do not move with a swap.
    dynamic "ip_restriction" {
      for_each = var.deploy_ip_ranges
      content {
        name       = "deploy-${ip_restriction.key}"
        priority   = 200 + ip_restriction.key
        action     = "Allow"
        ip_address = ip_restriction.value
      }
    }

    # The deployment endpoint (SCM) is closed except for the release runner ranges.
    scm_ip_restriction_default_action = "Deny"
    dynamic "scm_ip_restriction" {
      for_each = var.deploy_ip_ranges
      content {
        name       = "deploy-${scm_ip_restriction.key}"
        priority   = 100 + scm_ip_restriction.key
        action     = "Allow"
        ip_address = scm_ip_restriction.value
      }
    }

    application_stack {
      java_server         = "JAVA"
      java_server_version = "21"
      java_version        = "21"
    }
  }

  app_settings = merge(local.app_settings, local.secret_app_settings, local.monitoring_app_settings)
  tags         = local.tags
}
