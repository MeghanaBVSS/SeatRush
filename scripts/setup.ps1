<#
.SYNOPSIS  Creates .env with random secrets. Keeps an existing one.
#>
. "$PSScriptRoot/common.ps1"
if (Test-Path .env) { Write-Host '.env already exists, keeping it.'; return }

function New-Secret([int]$Bytes) {
    $buffer = New-Object byte[] $Bytes
    $random = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $random.GetBytes($buffer) } finally { $random.Dispose() }
    -join ($buffer | ForEach-Object { $_.ToString('x2') })
}

$lines = foreach ($line in Get-Content .env.example) {
    switch -Regex ($line) {
        '^(DB|REDIS)_PASSWORD=$' { $line + (New-Secret 24); break }
        '^(JWT|ADMISSION|TICKET|MOCK_WEBHOOK)_SECRET=$' { $line + (New-Secret 32); break }
        '^DEMO_\w+_PASSWORD=$' { $line + (New-Secret 9); break }
        default { $line }
    }
}
# LF and no byte order mark, so Docker Compose reads it the same way everywhere.
[IO.File]::WriteAllText((Join-Path $Root '.env'), (($lines -join "`n") + "`n"), (New-Object Text.UTF8Encoding $false))
Write-Host 'Created .env with random secrets. Next: scripts/start.ps1'
