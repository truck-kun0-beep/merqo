# =============================================================================
# Merqo - Read-only courier credential probe.
#
# Reads COURIER_MODE and courier environment variables (PATHAO_*, STEADFAST_*),
# reports presence without printing secret values, and checks courier credentials
# via the running backend's read-only endpoint (/api/v1/shipping/couriers/*/credentials)
# without ever creating a parcel.
# =============================================================================

[CmdletBinding()]
param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$Username = "owner",
    [string]$Password = "owner123"
)

$ErrorActionPreference = "Stop"
$base = $BaseUrl.TrimEnd('/')

function Show-EnvPresence([string]$Name) {
    $val = [Environment]::GetEnvironmentVariable($Name)
    $state = if ([string]::IsNullOrWhiteSpace($val)) { "missing" } else { "set" }
    Write-Host ("  {0,-24} : {1}" -f $Name, $state)
}

Write-Host "Courier Environment Variables (values never printed):"
Show-EnvPresence "COURIER_MODE"
Show-EnvPresence "PATHAO_BASE_URL"
Show-EnvPresence "PATHAO_CLIENT_ID"
Show-EnvPresence "PATHAO_CLIENT_SECRET"
Show-EnvPresence "PATHAO_USERNAME"
Show-EnvPresence "PATHAO_PASSWORD"
Show-EnvPresence "PATHAO_STORE_ID"
Show-EnvPresence "STEADFAST_BASE_URL"
Show-EnvPresence "STEADFAST_API_KEY"
Show-EnvPresence "STEADFAST_SECRET_KEY"

Write-Host ""
Write-Host "Probing backend read-only courier credential endpoint at $base ..."
$session = New-Object Microsoft.PowerShell.Commands.WebRequestSession

try {
    $status = Invoke-RestMethod -Uri "$base/api/v1/auth/status" -Method Get -TimeoutSec 10
    Write-Host ("  Backend courierMode    : {0}" -f $status.courierMode)
} catch {
    Write-Host ("ERROR: Could not reach backend at $base/api/v1/auth/status : " + $_.Exception.Message) -ForegroundColor Red
    exit 1
}

$loginBody = @{ identifier = $Username; password = $Password } | ConvertTo-Json
try {
    Invoke-RestMethod -Uri "$base/api/v1/auth/login" -Method Post -ContentType "application/json" -Body $loginBody -WebSession $session -TimeoutSec 10 | Out-Null
} catch {
    Write-Host ("ERROR: Sign in failed for '$Username' at $base/api/v1/auth/login : " + $_.Exception.Message) -ForegroundColor Red
    exit 1
}

$failed = $false
foreach ($courier in @("PATHAO", "STEADFAST")) {
    try {
        $check = Invoke-RestMethod -Uri "$base/api/v1/shipping/couriers/$courier/credentials" -Method Get -WebSession $session -TimeoutSec 20
        Write-Host ("  [{0}] configured={1}, reachable={2}, message={3}" -f $check.courier, $check.configured, $check.reachable, $check.message)
        if ($status.courierMode -eq "live" -and (-not $check.configured -or -not $check.reachable)) {
            $failed = $true
        }
    } catch {
        Write-Host ("  [{0}] FAIL: {1}" -f $courier, $_.Exception.Message) -ForegroundColor Red
        $failed = $true
    }
}

try {
    $csrfCookie = $session.Cookies.GetCookies([uri]$base) | Where-Object { $_.Name -eq "XSRF-TOKEN" } | Select-Object -First 1
    $headers = @{}
    if ($csrfCookie) { $headers["X-XSRF-TOKEN"] = $csrfCookie.Value }
    Invoke-RestMethod -Uri "$base/api/v1/auth/logout" -Method Post -Headers $headers -WebSession $session -TimeoutSec 10 | Out-Null
} catch { }

if ($failed) {
    exit 1
}
exit 0
