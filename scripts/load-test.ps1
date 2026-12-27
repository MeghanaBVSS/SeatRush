<#
.SYNOPSIS  Sells 100 seats to a crowd through the public API, then checks the result in PostgreSQL.
.DESCRIPTION
    Starts a separate copy of SeatRush with its own database, so demo data is never touched, and removes it afterwards.
    Stop SeatRush first (scripts/stop.ps1) when memory is short. Use the "Load test" GitHub workflow for 5,000 customers.
.PARAMETER Users  Number of customers. Each stage must pass before the next one starts.
.PARAMETER Failover  Runs two backend instances and kills one of them in the middle of each stage. Needs about 1 GB more.
.PARAMETER Keep   Leaves the copy running afterwards.
.EXAMPLE  scripts/load-test.ps1 -Users 100,500
#>
param([string[]]$Users = @('100', '500'), [switch]$NoBuild, [switch]$Failover, [switch]$Keep, [switch]$Force)
. "$PSScriptRoot/common.ps1"
Assert-Docker
# "powershell -File" passes 100,500 as one piece of text, so the list is split here.
$stages = @($Users -split ',' | ForEach-Object { [int]$_ })
$null = Read-DotEnv
Assert-Memory -NeededGB ($(if ($Failover) { 5 } else { 3.5 }) + [math]::Round(($stages | Measure-Object -Maximum).Maximum / 1000, 1)) -Force:$Force

$compose = @('compose', '-p', 'seatrush-load', '-f', 'docker-compose.yml', '-f', 'docker-compose.load.yml')
if ($Failover) { $compose += @('-f', 'docker-compose.scale.yml') }
$out = Join-Path $Root 'load/out'
New-Item -ItemType Directory -Force $out | Out-Null
$previousPort = $env:WEB_PORT
$env:WEB_PORT = '18090'

function Invoke-Sql([string]$File, [string[]]$Variables) {
    $arguments = $compose + @('exec', '-T', 'postgres', 'psql', '-U', 'seatrush', '-d', 'seatrush', '-X', '-v', 'ON_ERROR_STOP=1') + $Variables
    $output = Get-Content (Join-Path $Root $File) -Raw | docker @arguments
    if ($LASTEXITCODE -ne 0) { throw "$File failed" }
    $output
}

# Peak CPU and memory of every container, from the samples that "docker stats" streamed during the run.
function Get-Peaks([string]$File) {
    $peaks = @{}
    foreach ($line in Get-Content $File) {
        if ($line -notmatch 'seatrush-load-([a-z0-9]+)-\S*\t([\d.]+)%\t([\d.]+)([KMG]i)B') { continue }
        $memory = [double]$Matches[3] * @{ Ki = 1 / 1024; Mi = 1; Gi = 1024 }[$Matches[4]]
        $entry = $peaks[$Matches[1]]
        if (-not $entry) { $entry = $peaks[$Matches[1]] = @{ cpuPercent = 0.0; memoryMiB = 0.0 } }
        $entry.cpuPercent = [math]::Max($entry.cpuPercent, [double]$Matches[2])
        $entry.memoryMiB = [math]::Round([math]::Max($entry.memoryMiB, $memory), 0)
    }
    $peaks
}

$failed = $false
try {
    if (-not $NoBuild) {
        Invoke-Checked docker @compose build backend
        Invoke-Checked docker @compose build web
    }
    Invoke-Checked docker @compose up -d --no-build --wait --wait-timeout 240
    foreach ($count in $stages) {
        $run = "$count-$(Get-Date -Format 'yyyyMMddHHmmss')"
        Write-Host "`n=== $count customers for 100 seats (run $run) ==="
        Invoke-Sql 'load/customers.sql' @('-v', "run=$run", '-v', "users=$count") | Out-Null

        $samples = Join-Path $out 'stats.txt'
        $ids = @(docker @compose ps -q)
        $watcher = Start-Process docker -ArgumentList (@('stats', '--format', '"{{.Name}}\t{{.CPUPerc}}\t{{.MemUsage}}"') + $ids) -RedirectStandardOutput $samples -PassThru -NoNewWindow
        $log = Join-Path $out "k6-$count.log"
        $arrival = [math]::Max(5, [math]::Min(10, [int]($count / 250)))
        $killer = $null
        if ($Failover) {
            $victim = @(docker @compose ps -q backend)[0]
            # A crash, not a shutdown: requests in progress are lost and nothing is cleaned up.
            $killer = Start-Job -ArgumentList $victim, ($arrival + 10) -ScriptBlock { param($id, $after) Start-Sleep -Seconds $after; docker kill $id | Out-Null; "One of two instances was killed after about $after seconds." }
        }
        docker @compose run --rm -e "USERS=$count" -e "MAX_ERROR_RATE=$(if ($Failover) { 0.01 } else { 0.001 })" -e "RUN_ID=$run" -e "ARRIVAL_SECONDS=$arrival" k6 2>&1 | ForEach-Object { "$_" } | Tee-Object -FilePath $log
        $k6 = $LASTEXITCODE
        if ($killer) {
            Write-Host (Receive-Job $killer -Wait -AutoRemoveJob)
            Invoke-Checked docker @compose up -d --no-build --wait --wait-timeout 120 backend
        }
        Stop-Process -Id $watcher.Id -ErrorAction SilentlyContinue

        $match = Select-String -Path $log -Pattern 'EVENT_ID=([0-9a-f-]{36})' | Select-Object -First 1
        if (-not $match) { throw "k6 did not create the event. See $log" }
        $eventId = $match.Matches[0].Groups[1].Value
        Start-Sleep -Seconds 5 # the outbox and its consumers catch up

        Write-Host "`nChecked in PostgreSQL:"
        $table = Invoke-Sql 'load/verify.sql' @('-v', "event=$eventId")
        $table | Write-Host
        $rows = Invoke-Sql 'load/verify.sql' @('-v', "event=$eventId", '-At', '-F', '|')
        $checks = @($rows | Where-Object { $_ -match '\|(PASS|FAIL)$' } | ForEach-Object {
            $c = $_ -split '\|'
            [ordered]@{ invariant = $c[1]; expected = [long]$c[2]; actual = [long]$c[3]; result = $c[4] }
        })
        $seen = @($rows | Where-Object { $_ -notmatch '\|(PASS|FAIL)$' })[-1] -split '\|'

        $passed = $k6 -eq 0 -and $checks.Count -eq 18 -and -not ($checks | Where-Object { $_.result -ne 'PASS' })
        $result = [ordered]@{
            run = $run; users = $count; failover = [bool]$Failover; passed = $passed; eventId = $eventId; at = (Get-Date).ToUniversalTime().ToString('s') + 'Z'
            commit = "$(git rev-parse --short HEAD 2>$null)"
            environment = [ordered]@{
                docker = docker info --format '{{.ServerVersion}}, {{.OperatingSystem}}, kernel {{.KernelVersion}}, {{.NCPU}} CPUs, {{.MemTotal}} bytes of memory'
                runner = if ($env:GITHUB_ACTIONS) { 'GitHub Actions' } else { 'local' }
            }
            evidence = [ordered]@{ holds = [int]$seen[0]; expiredHolds = [int]$seen[1]; expiredSeatsSoldLater = [int]$seen[2]; bookings = [int]$seen[3]; declinedPayments = [int]$seen[4]; latePaymentsRefunded = [int]$seen[5] }
            invariants = $checks
            peaks = Get-Peaks $samples
            k6 = (Get-Content (Join-Path $out 'summary.json') -Raw | ConvertFrom-Json).metrics
        }
        $result | ConvertTo-Json -Depth 12 | Set-Content (Join-Path $out "result-$(if ($Failover) { 'failover-' })$count.json")
        Write-Host "Peak use:"; $result.peaks.GetEnumerator() | Sort-Object Name | ForEach-Object { Write-Host ("  {0,-9} {1,6:n0}% CPU  {2,6:n0} MiB" -f $_.Name, $_.Value.cpuPercent, $_.Value.memoryMiB) }
        Write-Host "$(if ($passed) { 'PASSED' } else { 'FAILED' }): load/out"
        if (-not $passed) { $failed = $true; Invoke-Checked docker @compose logs --no-color backend | Out-File (Join-Path $out 'backend.log'); break }
    }
} finally {
    if (-not $Keep) { docker @compose --profile k6 down --volumes --timeout 5 }
    $env:WEB_PORT = $previousPort
}
if ($failed) { exit 1 }
