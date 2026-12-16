$ErrorActionPreference = "Stop"

$repoRoot = Resolve-Path (Join-Path $PSScriptRoot "..\..")
$envFile = Join-Path $repoRoot ".env"
if (-not (Test-Path $envFile)) {
    $envFile = Join-Path $repoRoot "backend\.env"
}
if (-not (Test-Path $envFile)) {
    throw "No .env file found in repo root or backend/"
}

Get-Content $envFile | ForEach-Object {
    if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
        [Environment]::SetEnvironmentVariable($matches[1], $matches[2].Trim('"'), 'Process')
    }
}

if ($env:DB_SCHEMA -ne "velan_dev") {
    throw "Refusing to start: DB_SCHEMA must be 'velan_dev' (got '$($env:DB_SCHEMA)')."
}

$env:SPRING_PROFILES_ACTIVE = "local-db"
Push-Location (Join-Path $repoRoot "backend")
try {
    .\mvnw.cmd spring-boot:run
} finally {
    Pop-Location
}
