# Shared by the other scripts. Every command names the SeatRush project, so nothing else on this machine is touched.
$ErrorActionPreference = 'Stop'
$Root = Split-Path $PSScriptRoot -Parent
Set-Location $Root

# Uses $args on purpose: declared parameters would let PowerShell claim switches such as "-d" for itself.
function Invoke-Checked {
    $command, $arguments = $args
    & $command @arguments
    if ($LASTEXITCODE -ne 0) { throw "'$command $($arguments -join ' ')' failed with exit code $LASTEXITCODE" }
}

function Assert-Docker {
    if (-not (Get-Command docker -ErrorAction SilentlyContinue)) { throw 'Docker is not installed. Install Docker Desktop and run this again.' }
    docker info --format '{{.ServerVersion}}' 2>$null | Out-Null
    if ($LASTEXITCODE -ne 0) { throw 'Docker is not running. Start Docker Desktop and run this again.' }
}

# Reads .env without printing it.
function Read-DotEnv {
    $file = Join-Path $Root '.env'
    if (-not (Test-Path $file)) { throw 'There is no .env yet. Run scripts/setup.ps1 first.' }
    $values = @{}
    foreach ($line in Get-Content $file) { if ($line -match '^([A-Z0-9_]+)=(.*)$') { $values[$Matches[1]] = $Matches[2] } }
    $values
}

# Free physical memory in GB, or $null where it cannot be read.
function Get-FreeMemory {
    if ($env:OS -eq 'Windows_NT') { return [math]::Round((Get-CimInstance Win32_OperatingSystem).FreePhysicalMemory / 1MB, 1) }
    if (Test-Path /proc/meminfo) { return [math]::Round([long]((Get-Content /proc/meminfo | Select-String '^MemAvailable:\s+(\d+)').Matches[0].Groups[1].Value) / 1MB, 1) }
}

function Assert-Memory {
    param([double]$NeededGB, [switch]$Force)
    $free = Get-FreeMemory
    if ($null -eq $free) { return }
    Write-Host "Free memory: $free GB (this needs about $NeededGB GB)"
    if ($free -lt $NeededGB -and -not $Force) {
        throw 'Not enough free memory, so nothing was started. Close some applications, or add -Force to continue anyway.'
    }
}

# The address of the adapter that has a gateway, which leaves out Docker, WSL and VPN-only adapters.
function Get-LanAddress {
    $config = Get-NetIPConfiguration | Where-Object { $_.IPv4DefaultGateway -and $_.NetAdapter.Status -eq 'Up' } | Select-Object -First 1
    if (-not $config) { throw 'This computer is not connected to a local network.' }
    return @($config.IPv4Address)[0].IPAddress
}
