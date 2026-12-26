<#
.SYNOPSIS  Prints the demo accounts and a five-minute walkthrough, and opens the site.
#>
param([switch]$NoBrowser)
. "$PSScriptRoot/common.ps1"
$settings = Read-DotEnv
$url = "http://localhost:$(if ($settings.WEB_PORT) { $settings.WEB_PORT } else { '18080' })"
try { Invoke-RestMethod "$url/api/events" -TimeoutSec 5 | Out-Null } catch { throw "SeatRush does not answer at $url. Run scripts/start.ps1 first." }

Write-Host @"

  $url

  Customer       alex@seatrush.demo    $($settings.DEMO_CUSTOMER_PASSWORD)
  Administrator  admin@seatrush.demo   $($settings.DEMO_ADMIN_PASSWORD)

  1. Open The Tinker's Moon in two different browsers, signed in as two people.
     Hold seats in one and watch them change in the other.
  2. At checkout choose "Decline", then "Approve". The hold survives the decline.
  3. Open the ticket, then cancel it. The refund completes and the seats return to the map.
  4. Open Halcyon Drive. The waiting room comes first, and its map address cannot be opened directly.
  5. Sign in as the administrator for live revenue, holds, waiting rooms and the audit history.

  The full script is in docs/DEMO.md.
"@
if (-not $NoBrowser) { Start-Process $url }
