<#
.SYNOPSIS
  Idempotently seeds one active test user per role (ADMIN, PM, DESIGNER, OPERATOR, QC, MANAGEMENT)
  with prefix TEST- in the velan_dev schema. Refuses to run on any other schema.
#>
param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$Schema = $env:DB_SCHEMA,
    [string]$AdminUsername = "admin",
    [string]$AdminPassword = "Admin@12345!"
)

$ErrorActionPreference = "Stop"

if ($Schema -and $Schema -ne "velan_dev") {
    throw "Refusing to run: connected schema '$Schema' is not 'velan_dev'."
}

Write-Host "Logging in as $AdminUsername to $BaseUrl..."
$loginResp = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/auth/login" `
    -ContentType "application/json" `
    -Body (@{ username = $AdminUsername; password = $AdminPassword } | ConvertTo-Json)

$headers = @{ Authorization = "Bearer $($loginResp.accessToken)" }

$roles = @("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")
$existing = (Invoke-RestMethod -Method Get -Uri "$BaseUrl/api/v1/users?size=200" -Headers $headers).content

foreach ($role in $roles) {
    $uname = "TEST-$role"
    $found = $existing | Where-Object { $_.username -eq $uname }
    if ($found) {
        Write-Host "[SKIP] $uname already exists (id=$($found.id))"
        continue
    }
    $body = @{
        username    = $uname
        displayName = "Test $role"
        email       = "$($uname.ToLower())@velan.local"
        role        = $role
    } | ConvertTo-Json

    $created = Invoke-RestMethod -Method Post -Uri "$BaseUrl/api/v1/users" `
        -Headers $headers -ContentType "application/json" -Body $body
    Write-Host "[CREATED] $uname | tempPassword=$($created.temporaryPassword)"
}
