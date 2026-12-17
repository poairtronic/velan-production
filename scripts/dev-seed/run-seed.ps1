param(
    [ValidateSet("seed", "cleanup")]
    [string]$Action = "seed"
)

Get-Content .env | ForEach-Object {
    if ($_ -match '^\s*([^#][^=]+)=(.*)$') {
        Set-Item -Path "env:$($matches[1].Trim())" -Value $matches[2].Trim()
    }
}

$profile = $env:SPRING_PROFILES_ACTIVE
$dbUrl = $env:DATABASE_URL

if ($profile -notin @("dev", "local-db")) {
    Write-Error "GUARD FAILED: SPRING_PROFILES_ACTIVE must be 'dev' or 'local-db' (got '$profile')."
    exit 1
}
if (-not $dbUrl -or $dbUrl -match "prod|main" -or $dbUrl -notmatch "velan_dev") {
    Write-Error "GUARD FAILED: DATABASE_URL does not look like the dev database (velan_dev)."
    exit 1
}

Write-Host "Guard passed (profile=$profile). Running $Action..."
$sqlFile = Join-Path $PSScriptRoot "$Action.sql"
Write-Host "SQL file ready: $sqlFile"
