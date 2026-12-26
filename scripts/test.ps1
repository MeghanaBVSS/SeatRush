<#
.SYNOPSIS  Runs the tests that fit on this machine. Without parameters: unit tests of the backend and the frontend.
.PARAMETER Integration  Also runs the backend tests against real PostgreSQL, Redis and Kafka containers (needs about 4 GB).
.PARAMETER Browser      Also runs the browser tests against the running site (scripts/start.ps1 -ForTests first).
#>
param([switch]$Integration, [switch]$Browser, [switch]$Force)
. "$PSScriptRoot/common.ps1"
$maven = if ($env:OS -eq 'Windows_NT') { '.\mvnw.cmd' } else { './mvnw' }

Push-Location backend
try {
    if ($Integration) {
        Assert-Docker
        Assert-Memory -NeededGB 4 -Force:$Force
        Invoke-Checked $maven -B verify
    } else { Invoke-Checked $maven -B test }
} finally { Pop-Location }

Push-Location frontend
try {
    if (-not (Test-Path node_modules)) { Invoke-Checked npm ci --no-audit --no-fund }
    Invoke-Checked npm run lint
    Invoke-Checked npm test
    if ($Browser) {
        $settings = Read-DotEnv
        $env:BASE_URL = "http://localhost:$(if ($settings.WEB_PORT) { $settings.WEB_PORT } else { '18080' })"
        $env:DEMO_ADMIN_PASSWORD = $settings.DEMO_ADMIN_PASSWORD
        Invoke-Checked npx playwright install chromium
        Invoke-Checked npx playwright test
    }
} finally { Pop-Location }
