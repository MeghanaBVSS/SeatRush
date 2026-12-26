locals {
  generated = {
    DB_PASSWORD            = 32
    REDIS_PASSWORD         = 32
    JWT_SECRET             = 64
    ADMISSION_SECRET       = 64
    TICKET_SECRET          = 64
    MOCK_WEBHOOK_SECRET    = 64
    DEMO_ADMIN_PASSWORD    = 20
    DEMO_CUSTOMER_PASSWORD = 20
  }
}

resource "random_password" "secret" {
  for_each = local.generated
  length   = each.value
  special  = false
}

resource "aws_secretsmanager_secret" "app" {
  name_prefix             = "${var.name}-app-"
  recovery_window_in_days = var.protect_data ? 7 : 0
}

resource "aws_secretsmanager_secret_version" "app" {
  secret_id     = aws_secretsmanager_secret.app.id
  secret_string = jsonencode({ for key, value in random_password.secret : key => value.result })
}
