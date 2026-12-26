<#
.SYNOPSIS  Shows the health, memory use and address of SeatRush.
#>
. "$PSScriptRoot/common.ps1"
Assert-Docker
$settings = Read-DotEnv
Invoke-Checked docker compose ps --format 'table {{.Service}}\t{{.Status}}\t{{.Ports}}'
$ids = @(docker compose ps -q)
if ($ids.Count -eq 0) { Write-Host "`nSeatRush is not running. Start it with scripts/start.ps1"; return }
Write-Host ''
Invoke-Checked docker stats --no-stream --format 'table {{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}' @ids
$url = "http://localhost:$(if ($settings.WEB_PORT) { $settings.WEB_PORT } else { '18080' })"
try {
    $events = Invoke-RestMethod "$url/api/events" -TimeoutSec 5
    Write-Host "`n$url answers, with $($events.total) events on sale. Free memory: $(Get-FreeMemory) GB"
} catch { Write-Host "`n$url does not answer yet: $($_.Exception.Message)" }
