output "load_balancer" {
  description = "Create a CNAME or alias record from the domain to this name."
  value       = aws_lb.main.dns_name
}

output "repositories" {
  value = { for name, repository in aws_ecr_repository.image : name => repository.repository_url }
}

output "demo_passwords" {
  description = "Command that reads the generated demo passwords."
  value       = "aws secretsmanager get-secret-value --region ${var.region} --secret-id ${aws_secretsmanager_secret.app.name} --query SecretString --output text"
}
