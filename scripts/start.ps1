<#
.SYNOPSIS  Builds and starts SeatRush, one image at a time, and waits until it is healthy.
.PARAMETER Light  Leaves Kafka out and delivers messages inside the backend. Saves about 0.7 GB.
.PARAMETER Phone  Also reachable from phones on the same private Wi-Fi, so ticket QR codes open there. Plain HTTP: use it on a network you trust.
.PARAMETER ForTests  Allows many sign-ups from one address, which the browser tests need. Keep it off otherwise.
.PARAMETER Force  Starts even when little memory is free.
#>
param([switch]$Light, [switch]$NoBuild, [switch]$ForTests, [switch]$Phone, [switch]$Force)
. "$PSScriptRoot/common.ps1"
Assert-Docker
if (-not (Test-Path .env)) { & "$PSScriptRoot/setup.ps1" }
$settings = Read-DotEnv
Assert-Memory -NeededGB $(if ($Light) { 2 } else { 3 }) -Force:$Force

$port = if ($settings.WEB_PORT) { $settings.WEB_PORT } else { '18080' }
$site = "http://localhost:$port"
if ($Phone) {
    $address = Get-LanAddress
    $env:WEB_BIND = '0.0.0.0'
    $env:PUBLIC_URL = "http://${address}:$port"
    $env:ALLOWED_ORIGINS = "$site,http://${address}:$port"
    $site = $env:PUBLIC_URL
}
if ($ForTests) { $env:REGISTRATIONS_PER_HOUR = '1000' }
$compose = @('compose', '-f', 'docker-compose.yml')
if ($Light) { $compose += @('-f', 'docker-compose.light.yml') }
if (-not $NoBuild) {
    # In sequence on purpose: building both at once is what makes a 16 GB laptop swap.
    Invoke-Checked docker @compose build backend
    Invoke-Checked docker @compose build web
}
Invoke-Checked docker @compose up -d --no-build --wait --wait-timeout 240 --remove-orphans

Write-Host "`nSeatRush is running at $site"
if ($Phone) {
    Write-Host 'Open that address on this computer too, so the QR codes carry it. If the phone cannot connect, allow Docker Desktop through Windows Firewall for private networks.'
    Remove-Item Env:WEB_BIND, Env:PUBLIC_URL, Env:ALLOWED_ORIGINS
}
if ($ForTests) { Remove-Item Env:REGISTRATIONS_PER_HOUR }
Write-Host 'Demo accounts: scripts/demo.ps1    Stop: scripts/stop.ps1'
