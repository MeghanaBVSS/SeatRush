resource "aws_ecr_repository" "image" {
  for_each             = toset(["backend", "web"])
  name                 = "${var.name}-${each.value}"
  image_tag_mutability = "IMMUTABLE"
  force_delete         = !var.protect_data
  image_scanning_configuration { scan_on_push = true }
}

resource "aws_ecr_lifecycle_policy" "image" {
  for_each   = aws_ecr_repository.image
  repository = each.value.name
  policy = jsonencode({ rules = [{
    rulePriority = 1, description = "Keep the last ten images", action = { type = "expire" }
    selection    = { tagStatus = "any", countType = "imageCountMoreThan", countNumber = 10 }
  }] })
}

# ---- load balancer ----
resource "aws_lb" "main" {
  name                       = var.name
  load_balancer_type         = "application"
  subnets                    = aws_subnet.public[*].id
  security_groups            = [aws_security_group.lb.id]
  idle_timeout               = 120 # seat updates travel over quiet WebSockets
  drop_invalid_header_fields = true
}

resource "aws_lb_target_group" "backend" {
  name_prefix          = "api-"
  port                 = 8080
  protocol             = "HTTP"
  target_type          = "ip"
  vpc_id               = aws_vpc.main.id
  deregistration_delay = 30
  health_check {
    port                = 8081
    path                = "/actuator/health/readiness"
    interval            = 10
    healthy_threshold   = 2
    unhealthy_threshold = 3
  }
  lifecycle { create_before_destroy = true }
}

resource "aws_lb_target_group" "web" {
  name_prefix          = "web-"
  port                 = 8080
  protocol             = "HTTP"
  target_type          = "ip"
  vpc_id               = aws_vpc.main.id
  deregistration_delay = 10
  health_check { path = "/healthz" }
  lifecycle { create_before_destroy = true }
}

resource "aws_lb_listener" "http" {
  load_balancer_arn = aws_lb.main.arn
  port              = 80
  protocol          = "HTTP"
  default_action {
    type = "redirect"
    redirect {
      port        = "443"
      protocol    = "HTTPS"
      status_code = "HTTP_301"
    }
  }
}

resource "aws_lb_listener" "https" {
  load_balancer_arn = aws_lb.main.arn
  port              = 443
  protocol          = "HTTPS"
  ssl_policy        = "ELBSecurityPolicy-TLS13-1-2-2021-06"
  certificate_arn   = var.certificate_arn
  default_action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.web.arn
  }
}

# The API is reached directly, so it sees the customer's address in X-Forwarded-For and rate limits work.
resource "aws_lb_listener_rule" "api" {
  listener_arn = aws_lb_listener.https.arn
  priority     = 10
  action {
    type             = "forward"
    target_group_arn = aws_lb_target_group.backend.arn
  }
  condition {
    path_pattern { values = ["/api/*", "/ws/*"] }
  }
}

# ---- containers ----
resource "aws_ecs_cluster" "main" { name = var.name }

resource "aws_cloudwatch_log_group" "app" {
  name              = "/ecs/${var.name}"
  retention_in_days = 14
}

data "aws_iam_policy_document" "ecs" {
  statement {
    actions = ["sts:AssumeRole"]
    principals {
      type        = "Service"
      identifiers = ["ecs-tasks.amazonaws.com"]
    }
  }
}

resource "aws_iam_role" "execution" {
  name_prefix        = "${var.name}-exec-"
  assume_role_policy = data.aws_iam_policy_document.ecs.json
}

resource "aws_iam_role_policy_attachment" "execution" {
  role       = aws_iam_role.execution.name
  policy_arn = "arn:aws:iam::aws:policy/service-role/AmazonECSTaskExecutionRolePolicy"
}

resource "aws_iam_role_policy" "secrets" {
  role = aws_iam_role.execution.id
  policy = jsonencode({ Version = "2012-10-17", Statement = [{
    Effect = "Allow", Action = "secretsmanager:GetSecretValue", Resource = aws_secretsmanager_secret.app.arn
  }] })
}

# The application itself calls no AWS API, so its role has no permissions.
resource "aws_iam_role" "task" {
  name_prefix        = "${var.name}-task-"
  assume_role_policy = data.aws_iam_policy_document.ecs.json
}

locals {
  backend_environment = merge({
    DB_HOST                       = aws_db_instance.main.address
    DB_PORT                       = "5432"
    REDIS_HOST                    = aws_elasticache_replication_group.main.primary_endpoint_address
    REDIS_PORT                    = "6379"
    SPRING_DATA_REDIS_SSL_ENABLED = "true"
    MESSAGING_TRANSPORT           = var.use_kafka ? "kafka" : "in-process"
    PAYMENT_PROVIDER              = "mock"
    SEED_DEMO                     = "true"
    SECURE_COOKIES                = "true"
    PUBLIC_URL                    = "https://${var.domain}"
    ALLOWED_ORIGINS               = "https://${var.domain}"
    LOG_FORMAT                    = "ecs"
    JAVA_TOOL_OPTIONS             = "-XX:MaxRAMPercentage=65 -XX:+ExitOnOutOfMemoryError"
    }, var.use_kafka ? {
    KAFKA_BOOTSTRAP                = aws_msk_cluster.main[0].bootstrap_brokers_tls
    SPRING_KAFKA_SECURITY_PROTOCOL = "SSL"
  } : {})
  log_options = { "awslogs-group" = aws_cloudwatch_log_group.app.name, "awslogs-region" = var.region }
}

resource "aws_ecs_task_definition" "backend" {
  family                   = "${var.name}-backend"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = 512
  memory                   = 1024
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task.arn
  runtime_platform { cpu_architecture = "X86_64" }
  container_definitions = jsonencode([{
    name             = "backend"
    image            = "${aws_ecr_repository.image["backend"].repository_url}:${var.image_tag}"
    essential        = true
    portMappings     = [{ containerPort = 8080 }, { containerPort = 8081 }]
    environment      = [for k, v in local.backend_environment : { name = k, value = v }]
    secrets          = [for k in keys(local.generated) : { name = k, valueFrom = "${aws_secretsmanager_secret.app.arn}:${k}::" }]
    stopTimeout      = 40
    logConfiguration = { logDriver = "awslogs", options = merge(local.log_options, { "awslogs-stream-prefix" = "backend" }) }
  }])
}

resource "aws_ecs_task_definition" "web" {
  family                   = "${var.name}-web"
  requires_compatibilities = ["FARGATE"]
  network_mode             = "awsvpc"
  cpu                      = 256
  memory                   = 512
  execution_role_arn       = aws_iam_role.execution.arn
  task_role_arn            = aws_iam_role.task.arn
  runtime_platform { cpu_architecture = "X86_64" }
  container_definitions = jsonencode([{
    name         = "web"
    image        = "${aws_ecr_repository.image["web"].repository_url}:${var.image_tag}"
    essential    = true
    portMappings = [{ containerPort = 8080 }]
    # Only static files come from here. The load balancer sends /api and /ws straight to the backend.
    environment      = [{ name = "BACKEND", value = "127.0.0.1:8080" }]
    logConfiguration = { logDriver = "awslogs", options = merge(local.log_options, { "awslogs-stream-prefix" = "web" }) }
  }])
}

resource "aws_ecs_service" "backend" {
  name                               = "backend"
  cluster                            = aws_ecs_cluster.main.id
  task_definition                    = aws_ecs_task_definition.backend.arn
  desired_count                      = var.backend_count
  launch_type                        = "FARGATE"
  health_check_grace_period_seconds  = 120
  deployment_minimum_healthy_percent = 100
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
  network_configuration {
    subnets         = aws_subnet.private[*].id
    security_groups = [aws_security_group.app.id]
  }
  load_balancer {
    target_group_arn = aws_lb_target_group.backend.arn
    container_name   = "backend"
    container_port   = 8080
  }
  depends_on = [aws_lb_listener_rule.api, aws_secretsmanager_secret_version.app]
  lifecycle { ignore_changes = [desired_count] } # owned by autoscaling
}

resource "aws_ecs_service" "web" {
  name            = "web"
  cluster         = aws_ecs_cluster.main.id
  task_definition = aws_ecs_task_definition.web.arn
  desired_count   = 1
  launch_type     = "FARGATE"
  deployment_circuit_breaker {
    enable   = true
    rollback = true
  }
  network_configuration {
    subnets         = aws_subnet.private[*].id
    security_groups = [aws_security_group.app.id]
  }
  load_balancer {
    target_group_arn = aws_lb_target_group.web.arn
    container_name   = "web"
    container_port   = 8080
  }
  depends_on = [aws_lb_listener.https]
}

resource "aws_appautoscaling_target" "backend" {
  service_namespace  = "ecs"
  resource_id        = "service/${aws_ecs_cluster.main.name}/${aws_ecs_service.backend.name}"
  scalable_dimension = "ecs:service:DesiredCount"
  min_capacity       = var.backend_count
  max_capacity       = max(4, var.backend_count) # 4 instances with 20 connections each fit the smallest database
}

resource "aws_appautoscaling_policy" "backend" {
  name               = "cpu"
  policy_type        = "TargetTrackingScaling"
  service_namespace  = aws_appautoscaling_target.backend.service_namespace
  resource_id        = aws_appautoscaling_target.backend.resource_id
  scalable_dimension = aws_appautoscaling_target.backend.scalable_dimension
  target_tracking_scaling_policy_configuration {
    target_value = 60
    predefined_metric_specification { predefined_metric_type = "ECSServiceAverageCPUUtilization" }
  }
}
