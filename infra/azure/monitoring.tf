# Metrics, logs and alerts (TASKS.md task 57). Production exposes only /actuator/health. The
# Application Insights Java agent reads the Micrometer metrics in-process, so no metrics endpoint
# is published. Every alert mails the action group. Thresholds are variables next to the SLOs.

resource "azurerm_log_analytics_workspace" "main" {
  name                = "log-${local.name}"
  location            = azurerm_resource_group.main.location
  resource_group_name = azurerm_resource_group.main.name
  sku                 = "PerGB2018"
  retention_in_days   = var.log_retention_days
  tags                = local.tags
}

resource "azurerm_application_insights" "main" {
  name                = "appi-${local.name}"
  location            = azurerm_resource_group.main.location
  resource_group_name = azurerm_resource_group.main.name
  workspace_id        = azurerm_log_analytics_workspace.main.id
  application_type    = "java"
  tags                = local.tags
}

locals {
  monitoring_app_settings = {
    APPLICATIONINSIGHTS_CONNECTION_STRING      = azurerm_application_insights.main.connection_string
    ApplicationInsightsAgent_EXTENSION_VERSION = "~3"
  }
}

resource "azurerm_monitor_action_group" "ops" {
  name                = "ag-${local.name}"
  resource_group_name = azurerm_resource_group.main.name
  short_name          = substr(replace(local.name, "-", ""), 0, 12)

  dynamic "email_receiver" {
    for_each = var.alert_emails
    content {
      name                    = "ops-${email_receiver.key}"
      email_address           = email_receiver.value
      use_common_alert_schema = true
    }
  }

  tags = local.tags
}

# --- Diagnostic logs into the workspace -------------------------------------------------------

resource "azurerm_monitor_diagnostic_setting" "web_app" {
  name                       = "to-log-analytics"
  target_resource_id         = azurerm_linux_web_app.main.id
  log_analytics_workspace_id = azurerm_log_analytics_workspace.main.id
  enabled_log { category = "AppServiceHTTPLogs" }
  enabled_log { category = "AppServiceConsoleLogs" }
  enabled_log { category = "AppServicePlatformLogs" }
  enabled_metric { category = "AllMetrics" }
}

resource "azurerm_monitor_diagnostic_setting" "postgres" {
  name                       = "to-log-analytics"
  target_resource_id         = azurerm_postgresql_flexible_server.main.id
  log_analytics_workspace_id = azurerm_log_analytics_workspace.main.id
  enabled_log { category = "PostgreSQLLogs" }
  enabled_metric { category = "AllMetrics" }
}

resource "azurerm_monitor_diagnostic_setting" "key_vault" {
  name                       = "to-log-analytics"
  target_resource_id         = azurerm_key_vault.main.id
  log_analytics_workspace_id = azurerm_log_analytics_workspace.main.id
  enabled_log { category = "AuditEvent" }
  enabled_metric { category = "AllMetrics" }
}

resource "azurerm_monitor_diagnostic_setting" "front_door" {
  name                       = "to-log-analytics"
  target_resource_id         = azurerm_cdn_frontdoor_profile.main.id
  log_analytics_workspace_id = azurerm_log_analytics_workspace.main.id
  enabled_log { category = "FrontDoorAccessLog" }
  enabled_log { category = "FrontDoorWebApplicationFirewallLog" }
  enabled_metric { category = "AllMetrics" }
}

# --- Metric alerts ------------------------------------------------------------------------------

locals {
  metric_alerts = {
    app-health = {
      scope       = azurerm_linux_web_app.main.id, namespace = "Microsoft.Web/sites", metric = "HealthCheckStatus"
      aggregation = "Average", operator = "LessThan", threshold = 100, severity = 0
      description = "Health check below 100 %: at least one instance reports DOWN."
    }
    app-cpu = {
      scope       = azurerm_service_plan.main.id, namespace = "Microsoft.Web/serverfarms", metric = "CpuPercentage"
      aggregation = "Average", operator = "GreaterThan", threshold = 80, severity = 2
      description = "App Service plan CPU above 80 %."
    }
    app-memory = {
      scope       = azurerm_service_plan.main.id, namespace = "Microsoft.Web/serverfarms", metric = "MemoryPercentage"
      aggregation = "Average", operator = "GreaterThan", threshold = 85, severity = 2
      description = "App Service plan memory above 85 %."
    }
    db-cpu = {
      scope       = azurerm_postgresql_flexible_server.main.id, namespace = "Microsoft.DBforPostgreSQL/flexibleServers", metric = "cpu_percent"
      aggregation = "Average", operator = "GreaterThan", threshold = 80, severity = 2
      description = "PostgreSQL CPU above 80 %."
    }
    db-storage = {
      scope       = azurerm_postgresql_flexible_server.main.id, namespace = "Microsoft.DBforPostgreSQL/flexibleServers", metric = "storage_percent"
      aggregation = "Average", operator = "GreaterThan", threshold = 80, severity = 1
      description = "PostgreSQL storage above 80 %."
    }
  }
}

resource "azurerm_monitor_metric_alert" "main" {
  for_each            = local.metric_alerts
  name                = "${each.key}-${local.name}"
  resource_group_name = azurerm_resource_group.main.name
  scopes              = [each.value.scope]
  description         = each.value.description
  severity            = each.value.severity
  frequency           = "PT1M"
  window_size         = "PT5M"

  criteria {
    metric_namespace = each.value.namespace
    metric_name      = each.value.metric
    aggregation      = each.value.aggregation
    operator         = each.value.operator
    threshold        = each.value.threshold
  }

  action {
    action_group_id = azurerm_monitor_action_group.ops.id
  }

  tags = local.tags
}

# --- Log alerts on Application Insights data ------------------------------------------------------

locals {
  log_alerts = {
    error-rate = {
      severity    = 1
      description = "Share of 5xx responses above ${var.slo_error_rate_percent} % in 15 minutes."
      query       = <<-KQL
        AppRequests
        | summarize total = count(), errors = countif(toint(ResultCode) >= 500)
        | where total > 0 and 100.0 * errors / total > ${var.slo_error_rate_percent}
      KQL
    }
    latency-p95 = {
      severity    = 2
      description = "p95 response time above ${var.slo_p95_ms} ms in 15 minutes (PDF extracts excluded)."
      query       = <<-KQL
        AppRequests
        | where Name !endswith "/pdf"
        | summarize p95 = percentile(DurationMs, 95)
        | where p95 > ${var.slo_p95_ms}
      KQL
    }
    connection-pool = {
      severity    = 2
      description = "Database connection pool saturated: requests wait for a connection."
      query       = <<-KQL
        AppMetrics
        | where Name == "hikaricp.connections.pending"
        | summarize pending = max(Max)
        | where pending > 0
      KQL
    }
    mail-failures = {
      severity    = 2
      description = "Outbound mail failed after all retries (MailService, counter mail.messages, outcome failed)."
      query       = <<-KQL
        AppMetrics
        | where Name == "mail.messages" and tostring(Properties["outcome"]) == "failed"
        | summarize failed = sum(Sum)
        | where failed > 0
      KQL
    }
    audit-chain = {
      severity    = 0
      description = "Audit hash chain invalid (gauge audit.chain.valid from the scheduled verification, TASKS.md task 22)."
      query       = <<-KQL
        AppMetrics
        | where Name == "audit.chain.valid"
        | summarize valid = min(Min)
        | where valid < 1
      KQL
    }
  }
}

resource "azurerm_monitor_scheduled_query_rules_alert_v2" "main" {
  for_each             = local.log_alerts
  name                 = "${each.key}-${local.name}"
  resource_group_name  = azurerm_resource_group.main.name
  location             = azurerm_resource_group.main.location
  scopes               = [azurerm_log_analytics_workspace.main.id]
  description          = each.value.description
  severity             = each.value.severity
  evaluation_frequency = "PT5M"
  window_duration      = "PT15M"

  criteria {
    query                   = each.value.query
    time_aggregation_method = "Count"
    operator                = "GreaterThan"
    threshold               = 0
  }

  action {
    action_groups = [azurerm_monitor_action_group.ops.id]
  }

  tags = local.tags
}

# PostgreSQL availability (and failed automatic operations such as backups) from Resource Health.
resource "azurerm_monitor_activity_log_alert" "postgres_health" {
  name                = "db-resource-health-${local.name}"
  resource_group_name = azurerm_resource_group.main.name
  location            = "global"
  scopes              = [azurerm_postgresql_flexible_server.main.id]
  description         = "PostgreSQL is unavailable or degraded according to Azure Resource Health."

  criteria {
    category = "ResourceHealth"
    resource_health {
      current = ["Degraded", "Unavailable"]
    }
  }

  action {
    action_group_id = azurerm_monitor_action_group.ops.id
  }

  tags = local.tags
}
