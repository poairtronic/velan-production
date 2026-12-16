<#
.SYNOPSIS
  Idempotently seeds one active test user per role (ADMIN, PM, DESIGNER, OPERATOR, QC, MANAGEMENT)
  with prefix TEST- in the velan_dev schema. Refuses to run on any other schema.
#>
param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$Schema = $env:DB_SCHEMA,
    [string]$AdminLogin = $env:BOOTSTRAP_ADMIN_LOGIN,
    [string]$AdminPassword = $env:BOOTSTRAP_ADMIN_PASSWORD
)

$ErrorActionPreference = "Stop"

if (-not $AdminLogin -or -not $AdminPassword) {
    $envFile = Join-Path (Resolve-Path (Join-Path $PSScriptRoot "..\..")) ".env"
    if (Test-Path $envFile) {
        Get-Content $envFile | ForEach-Object {
            if ($_ -match '^\s*([^#=\s]+)\s*=\s*(.*?)\s*$') {
                [Environment]::SetEnvironmentVariable($matches[1], $matches[2].Trim('"'), 'Process')
            }
        }
        if (-not $AdminLogin) { $AdminLogin = $env:BOOTSTRAP_ADMIN_LOGIN }
        if (-not $AdminPassword) { $AdminPassword = $env:BOOTSTRAP_ADMIN_PASSWORD }
        if (-not $Schema) { $Schema = $env:DB_SCHEMA }
    }
}

if ($Schema -and $Schema -ne "velan_dev") {
    throw "Refusing to run: connected schema '$Schema' is not 'velan_dev'."
}

Write-Host "Logging in as $AdminLogin to $BaseUrl..."
$loginResp = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" `
    -ContentType "application/json" `
    -Body (@{ login = $AdminLogin; password = $AdminPassword } | ConvertTo-Json)

$headers = @{ Authorization = "Bearer $($loginResp.accessToken)" }

$roles = @("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")
$existing = (Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/users?size=100" -Headers $headers).content

foreach ($role in $roles) {
    $uname = "TEST-$role"
    $found = $existing | Where-Object { $_.login -eq $uname -or $_.username -eq $uname }
    if ($found) {
        Write-Host "[SKIP] $uname already exists (id=$($found.id))"
        continue
    }
    $body = @{
        name       = "Test $role"
        employeeId = $uname
        email      = "$($uname.ToLower())@velan.local"
        login      = $uname
        role       = $role
    } | ConvertTo-Json

    $created = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/users" `
        -Headers $headers -ContentType "application/json" -Body $body
    Write-Host "[CREATED] $uname | tempPassword=$($created.temporaryPassword)"
}
