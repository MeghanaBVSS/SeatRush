<#
.SYNOPSIS  Builds and starts SeatRush, one image at a time, and waits until it is healthy.
.PARAMETER Light  Leaves Kafka out and delivers messages inside the backend. Saves about 0.7 GB.
.PARAMETER Force  Starts even when little memory is free.
#>
param([switch]$Light, [switch]$NoBuild, [switch]$Force)
. "$PSScriptRoot/common.ps1"
Assert-Docker
if (-not (Test-Path .env)) { & "$PSScriptRoot/setup.ps1" }
$settings = Read-DotEnv
Assert-Memory -NeededGB $(if ($Light) { 2 } else { 3 }) -Force:$Force

$compose = @('compose', '-f', 'docker-compose.yml')
if ($Light) { $compose += @('-f', 'docker-compose.light.yml') }
if (-not $NoBuild) {
    # In sequence on purpose: building both at once is what makes a 16 GB laptop swap.
    Invoke-Checked docker @compose build backend
    Invoke-Checked docker @compose build web
}
Invoke-Checked docker @compose up -d --no-build --wait --wait-timeout 240 --remove-orphans

$port = if ($settings.WEB_PORT) { $settings.WEB_PORT } else { '18080' }
Write-Host "`nSeatRush is running at http://localhost:$port"
Write-Host 'Demo accounts: scripts/demo.ps1    Stop: scripts/stop.ps1'
