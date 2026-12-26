variable "region" {
  type    = string
  default = "us-east-1"
}

variable "name" {
  type    = string
  default = "seatrush"
}

variable "domain" {
  description = "Public host name, such as tickets.example.com. Point it at the load balancer after the first apply."
  type        = string
}

variable "certificate_arn" {
  description = "ARN of an issued ACM certificate for the domain, in the same region."
  type        = string
}

variable "image_tag" {
  description = "Tag of both images in ECR. Use a commit hash, never latest."
  type        = string
}

variable "backend_count" {
  type    = number
  default = 2
}

variable "use_kafka" {
  description = "true creates an MSK cluster (about 80 USD a month more). false delivers outbox messages inside the backend."
  type        = bool
  default     = false
}

variable "high_availability" {
  description = "true gives the database a standby, Redis a replica and every zone its own NAT gateway."
  type        = bool
  default     = false
}

variable "protect_data" {
  description = "Blocks accidental deletion of the database and keeps a final snapshot. Set to false before a teardown."
  type        = bool
  default     = true
}
