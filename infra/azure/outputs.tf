output "resource_group" {
  value = azurerm_resource_group.main.name
}

output "web_app_name" {
  value = azurerm_linux_web_app.main.name
}

output "postgres_host" {
  value = azurerm_postgresql_flexible_server.main.fqdn
}
