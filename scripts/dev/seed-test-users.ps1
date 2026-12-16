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

function Invoke-Api {
    param([string]$Method, [string]$Uri, [hashtable]$Headers = @{}, [object]$Body = $null)
    try {
        $params = @{ Method = $Method; Uri = $Uri; Headers = $Headers }
        if ($null -ne $Body) {
            $params.ContentType = "application/json"
            $params.Body = ($Body | ConvertTo-Json -Depth 5)
        }
        return Invoke-RestMethod @params
    } catch {
        $resp = $_.Exception.Response
        if ($resp) {
            $statusCode = [int]$resp.StatusCode
            $reader = New-Object System.IO.StreamReader($resp.GetResponseStream())
            $respBody = $reader.ReadToEnd()
            Write-Host "[ERROR] $Method $Uri -> HTTP $statusCode : $respBody" -ForegroundColor Red
        } else {
            Write-Host "[ERROR] $Method $Uri -> $($_.Exception.Message)" -ForegroundColor Red
        }
        throw
    }
}

Write-Host "Logging in as $AdminLogin to $BaseUrl..."
$loginResp = Invoke-Api -Method Post -Uri "$BaseUrl/api/v1/auth/login" -Body @{
    login    = $AdminLogin
    password = $AdminPassword
}
$headers = @{ Authorization = "Bearer $($loginResp.accessToken)" }

$deptResp = Invoke-Api -Method Get -Uri "$BaseUrl/api/v1/departments?size=10" -Headers $headers
$depts = if ($deptResp.items) { $deptResp.items } elseif ($deptResp.content) { $deptResp.content } else { $deptResp }
if (-not $depts -or $depts.Count -eq 0) {
    $dept = Invoke-Api -Method Post -Uri "$BaseUrl/api/v1/departments" -Headers $headers -Body @{
        code = "DEV-DEPT"
        name = "Dev Department"
    }
    $departmentId = $dept.id
} else {
    $departmentId = $depts[0].id
}

$secResp = Invoke-Api -Method Get -Uri "$BaseUrl/api/v1/sections?size=10" -Headers $headers
$sections = if ($secResp.items) { $secResp.items } elseif ($secResp.content) { $secResp.content } else { $secResp }
if (-not $sections -or $sections.Count -eq 0) {
    $sec = Invoke-Api -Method Post -Uri "$BaseUrl/api/v1/sections" -Headers $headers -Body @{
        code         = "DEV-SEC"
        name         = "Dev Section"
        departmentId = $departmentId
    }
    $sectionId = $sec.id
} else {
    $sectionId = $sections[0].id
}

$roles = @("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")
$usersResp = Invoke-Api -Method Get -Uri "$BaseUrl/api/v1/users?size=100" -Headers $headers
$existing = if ($usersResp.items) { $usersResp.items } elseif ($usersResp.content) { $usersResp.content } else { $usersResp }

foreach ($role in $roles) {
    $uname = "TEST-$role"
    $found = $existing | Where-Object { $_.login -eq $uname -or $_.username -eq $uname }
    if ($found) {
        Write-Host "[SKIP] $uname already exists (id=$($found.id))"
        continue
    }
    $body = @{
        name         = "Test $role"
        employeeId   = $uname
        departmentId = [string]$departmentId
        email        = "$($uname.ToLower())@velan.local"
        login        = $uname
        role         = $role
    }
    if ($role -in @("OPERATOR", "QC")) {
        $body.sectionIds = @([string]$sectionId)
    }
    $created = Invoke-Api -Method Post -Uri "$BaseUrl/api/v1/users" -Headers $headers -Body $body
    Write-Host "[CREATED] $uname | role=$role | tempPassword=$($created.temporaryPassword)"
}
