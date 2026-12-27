<#
.SYNOPSIS  Stops SeatRush. Data is kept.
.PARAMETER DeleteData  Also deletes the SeatRush volumes, after asking.
#>
param([switch]$DeleteData)
. "$PSScriptRoot/common.ps1"
Assert-Docker
# The monitoring services belong to an optional file, so they are named here or they would be left running.
$compose = @('compose', '-f', 'docker-compose.yml', '-f', 'docker-compose.observe.yml')
if ($DeleteData) {
    if ((Read-Host 'Delete all SeatRush data (bookings, accounts, events)? Type yes') -ne 'yes') { Write-Host 'Nothing was changed.'; return }
    Invoke-Checked docker @compose down --volumes
} else {
    Invoke-Checked docker @compose down
}
