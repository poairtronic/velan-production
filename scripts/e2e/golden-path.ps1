<#
.SYNOPSIS
End-to-end Golden Path + Full Security Matrix proof for Velan Production Backend (Phase 43A).
Runs against http://localhost:8080 (local-db profile, Neon schema velan_dev).
#>
[CmdletBinding()]
param(
    [string]$BaseUrl = "http://localhost:8080",
    [string]$EnvFile = ".env",
    [string]$CatalogCsvPath = "docs/api/endpoint-catalog.csv",
    [string]$ResultMarkdownPath = "docs/verification/E2E-RESULT-2026-12-15.md",
    [switch]$SkipCleanup
)

$ErrorActionPreference = "Stop"

# --- Load .env into Process environment ---
if (Test-Path $EnvFile) {
    Get-Content $EnvFile | ForEach-Object {
        if ($_ -match '^\s*([A-Za-z0-9_]+)=(.*)$') {
            [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
        }
    }
}

# --- Schema Guard: MUST be velan_dev ---
if ($env:DB_SCHEMA -ne 'velan_dev') {
    throw "GUARD ABORT: DB_SCHEMA must be 'velan_dev' (actual: '$($env:DB_SCHEMA)')."
}
if (-not $env:DATABASE_URL -or $env:DATABASE_URL -notmatch 'currentSchema=velan_dev') {
    throw "GUARD ABORT: DATABASE_URL must target currentSchema=velan_dev."
}

$pgJar = Get-ChildItem "$env:USERPROFILE\.m2\repository\org\postgresql\postgresql" -Recurse -Filter "postgresql-*.jar" |
    Where-Object { $_.Name -notmatch 'sources|javadoc' } |
    Select-Object -First 1 -ExpandProperty FullName
if (-not $pgJar) {
    throw "GUARD ABORT: PostgreSQL JDBC jar not found in $env:USERPROFILE\.m2\repository."
}

$schemaCheckJava = Join-Path $env:TEMP "velan_e2e_schema_guard.java"
[System.IO.File]::WriteAllText($schemaCheckJava, @'
import java.sql.*;
public class velan_e2e_schema_guard {
    public static void main(String[] args) throws Exception {
        try (Connection c = DriverManager.getConnection(
                System.getenv("DATABASE_URL"),
                System.getenv("DB_USER"),
                System.getenv("DB_PASSWORD"))) {
            c.setSchema("velan_dev");
            try (Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT current_schema(), (SELECT MAX(version) FROM velan_dev.flyway_schema_history)")) {
                rs.next();
                String schema = rs.getString(1);
                String flywayVer = rs.getString(2);
                if (!"velan_dev".equals(schema)) {
                    throw new IllegalStateException("GUARD ABORT: connected current_schema is " + schema);
                }
                System.out.println("SCHEMA_GUARD_OK=" + schema + " flyway=" + flywayVer);
            }
        }
    }
}
'@, (New-Object System.Text.UTF8Encoding($false)))

$guardOut = & java -cp $pgJar $schemaCheckJava 2>&1
if ($LASTEXITCODE -ne 0) {
    throw "GUARD ABORT: PostgreSQL schema check failed: $guardOut"
}
Write-Host "[GUARD] $guardOut" -ForegroundColor Green

# --- Result Tracking ---
$script:Results = New-Object System.Collections.Generic.List[object]
$script:PassCount = 0
$script:FailCount = 0

function Record-Step {
    param(
        [string]$Step,
        [string]$Endpoint,
        [string]$Role,
        [string]$Expected,
        [string]$Actual,
        [bool]$Passed,
        [string]$RequestId
    )
    $verdict = if ($Passed) { "PASS" } else { "FAIL" }
    if ($Passed) { $script:PassCount++ } else { $script:FailCount++ }
    $color = if ($Passed) { "Green" } else { "Red" }
    Write-Host ("[{0}] {1} | {2} | {3} | exp={4} act={5} | reqId={6}" -f $verdict, $Step, $Endpoint, $Role, $Expected, $Actual, $RequestId) -ForegroundColor $color
    $script:Results.Add([pscustomobject]@{
        Step = $Step
        Endpoint = $Endpoint
        Role = $Role
        Expected = $Expected
        Actual = $Actual
        Verdict = $verdict
        RequestId = $RequestId
    })
}

function Invoke-Api {
    param(
        [string]$Method,
        [string]$Path,
        [string]$Token = $null,
        [object]$Body = $null,
        [hashtable]$ExtraHeaders = @{},
        [string]$RawContentType = "application/json",
        [byte[]]$RawBytes = $null
    )
    $reqId = "E2E-" + [Guid]::NewGuid().ToString()
    $headers = @{ "X-Correlation-Id" = $reqId }
    if ($Token) {
        $headers["Authorization"] = "Bearer $Token"
    }
    foreach ($k in $ExtraHeaders.Keys) {
        $headers[$k] = $ExtraHeaders[$k]
    }
    $uri = "$BaseUrl$Path"
    $status = 0
    $data = $null
    $rawError = $null

    try {
        if ($RawBytes -ne $null) {
            $data = Invoke-RestMethod -Uri $uri -Method $Method -Headers $headers -Body $RawBytes -ContentType $RawContentType -TimeoutSec 30
        } elseif ($Body -ne $null) {
            $json = if ($Body -is [string]) { $Body } else { $Body | ConvertTo-Json -Depth 10 -Compress }
            $data = Invoke-RestMethod -Uri $uri -Method $Method -Headers $headers -Body $json -ContentType $RawContentType -TimeoutSec 30
        } else {
            $data = Invoke-RestMethod -Uri $uri -Method $Method -Headers $headers -TimeoutSec 30
        }
        $status = 200
        if ($Method -eq "POST" -and $Path -match "^/api/v1/(users|departments|sections|units|parameters|checklists|operations|machines|vendors|process-templates|purchase-orders|size-cards|rm-intake/available/.+/import|daily-priority/entries)") {
            # Note: Invoke-RestMethod abstracts 200 vs 201; treated as 2xx success
        }
    } catch {
        $ex = $_.Exception
        if ($ex.Response) {
            $status = [int]$ex.Response.StatusCode
            try {
                if ($_.ErrorDetails -and $_.ErrorDetails.Message) {
                    $rawError = $_.ErrorDetails.Message
                } else {
                    $stream = $ex.Response.GetResponseStream()
                    if ($stream.CanSeek) { $stream.Position = 0 }
                    $reader = New-Object System.IO.StreamReader($stream)
                    $rawError = $reader.ReadToEnd()
                    $reader.Close()
                }
                if ($rawError -and $rawError.Trim().StartsWith("{")) {
                    $data = $rawError | ConvertFrom-Json
                    if ($data.correlationId) { $reqId = $data.correlationId }
                }
            } catch {}
        } else {
            $status = -1
            $rawError = $ex.Message
        }
    }
    return [pscustomobject]@{
        Status = $status
        Data = $data
        RawError = $rawError
        RequestId = $reqId
        Ok = ($status -ge 200 -and $status -lt 300)
    }
}

function Assert-Api {
    param(
        [string]$Step,
        [string]$Endpoint,
        [string]$Role,
        [object]$Resp,
        [int[]]$ExpectedStatus = @(200, 201, 204),
        [scriptblock]$Condition = $null,
        [string]$ConditionDesc = "2xx"
    )
    $statusOk = $false
    if ($Resp.Ok -and ($ExpectedStatus -contains 200 -or $ExpectedStatus -contains 201 -or $ExpectedStatus -contains 204)) {
        $statusOk = $true
    } elseif ($ExpectedStatus -contains $Resp.Status) {
        $statusOk = $true
    }
    $condOk = $true
    if ($statusOk -and $Condition) {
        try {
            $condOk = [bool](& $Condition $Resp.Data)
        } catch {
            $condOk = $false
        }
    }
    $passed = $statusOk -and $condOk
    $actText = if ($Resp.Ok) { "2xx ($ConditionDesc=$condOk)" } else { "$($Resp.Status) $($Resp.RawError)" }
    if ($actText.Length -gt 120) { $actText = $actText.Substring(0, 120) + "..." }
    Record-Step -Step $Step -Endpoint $Endpoint -Role $Role -Expected (($ExpectedStatus -join "/") + " ($ConditionDesc)") -Actual $actText -Passed $passed -RequestId $Resp.RequestId
    return $passed
}

function New-MultipartBody {
    param(
        [string]$FieldName,
        [string]$FileName,
        [string]$FileContentType,
        [byte[]]$FileBytes
    )
    $boundary = "----VelanE2E" + [Guid]::NewGuid().ToString("N")
    $enc = [System.Text.Encoding]::UTF8
    $header = "--$boundary`r`nContent-Disposition: form-data; name=`"$FieldName`"; filename=`"$FileName`"`r`nContent-Type: $FileContentType`r`n`r`n"
    $footer = "`r`n--$boundary--`r`n"
    $hb = $enc.GetBytes($header)
    $fb = $enc.GetBytes($footer)
    $ms = New-Object System.IO.MemoryStream
    $ms.Write($hb, 0, $hb.Length)
    $ms.Write($FileBytes, 0, $FileBytes.Length)
    $ms.Write($fb, 0, $fb.Length)
    return [pscustomobject]@{
        Boundary = $boundary
        Bytes = $ms.ToArray()
    }
}

$RunId = (Get-Date -Format "yyyyMMddHHmmss")
$Pfx = "E2E-$RunId"
$LowerPfx = "e2e-$RunId"
$TodayIst = [System.TimeZoneInfo]::ConvertTimeBySystemTimeZoneId([DateTime]::UtcNow, "India Standard Time").ToString("yyyy-MM-dd")

Write-Host "=== Velan Production Golden-Path E2E Run: $Pfx (IST=$TodayIst) ===" -ForegroundColor Cyan

# --- Step 0: Health & Bootstrap Admin Login ---
$health = Invoke-Api -Method "GET" -Path "/actuator/health"
Assert-Api -Step "0.Health" -Endpoint "GET /actuator/health" -Role "ANON" -Resp $health -Condition { param($d) $d.status -eq "UP" } -ConditionDesc "status=UP" | Out-Null

$bootAuth = Invoke-Api -Method "POST" -Path "/api/v1/auth/login" -Body @{
    login = $env:BOOTSTRAP_ADMIN_LOGIN
    password = $env:BOOTSTRAP_ADMIN_PASSWORD
}
if (-not (Assert-Api -Step "0.BootstrapLogin" -Endpoint "POST /api/v1/auth/login" -Role "BOOTSTRAP_ADMIN" -Resp $bootAuth -Condition { param($d) [bool]$d.accessToken } -ConditionDesc "accessToken")) {
    throw "Cannot log in as bootstrap admin; aborting."
}
$BootToken = $bootAuth.Data.accessToken

# --- Pre-setup Dept & Sections for Step 1 Users (also verified in Step 2) ---
$deptResp = Invoke-Api -Method "POST" -Path "/api/v1/departments" -Token $BootToken -Body @{ code = "$Pfx-DEPT"; name = "$Pfx Department" }
Assert-Api -Step "2.DeptCreate" -Endpoint "POST /api/v1/departments" -Role "ADMIN" -Resp $deptResp -Condition { param($d) [bool]$d.id } -ConditionDesc "id created" | Out-Null
$DeptId = $deptResp.Data.id

# Prove live backend at $BaseUrl actually wrote to schema velan_dev
$backendSchemaCheckJava = Join-Path $env:TEMP "velan_e2e_backend_schema.java"
[System.IO.File]::WriteAllText($backendSchemaCheckJava, @'
import java.sql.*;
public class velan_e2e_backend_schema {
    public static void main(String[] args) throws Exception {
        try (Connection c = DriverManager.getConnection(System.getenv("DATABASE_URL"), System.getenv("DB_USER"), System.getenv("DB_PASSWORD"));
             PreparedStatement ps = c.prepareStatement("SELECT COUNT(*) FROM velan_dev.departments WHERE id = ?::uuid")) {
            ps.setString(1, args[0]);
            ResultSet rs = ps.executeQuery();
            rs.next();
            if (rs.getInt(1) != 1) {
                throw new IllegalStateException("GUARD ABORT: backend did not persist to velan_dev!");
            }
            System.out.println("BACKEND_SCHEMA_VERIFIED=velan_dev");
        }
    }
}
'@, (New-Object System.Text.UTF8Encoding($false)))
$bsOut = & java -cp $pgJar $backendSchemaCheckJava $DeptId 2>&1
if ($LASTEXITCODE -ne 0) { throw "GUARD ABORT: $bsOut" }
Write-Host "[GUARD] $bsOut" -ForegroundColor Green

$secAResp = Invoke-Api -Method "POST" -Path "/api/v1/sections" -Token $BootToken -Body @{ code = "$Pfx-SECA"; name = "$Pfx Section A" }
Assert-Api -Step "2.SecACreate" -Endpoint "POST /api/v1/sections" -Role "ADMIN" -Resp $secAResp -Condition { param($d) [bool]$d.id } -ConditionDesc "id created" | Out-Null
$SecAId = $secAResp.Data.id

$secBResp = Invoke-Api -Method "POST" -Path "/api/v1/sections" -Token $BootToken -Body @{ code = "$Pfx-SECB"; name = "$Pfx Section B" }
Assert-Api -Step "2.SecBCreate" -Endpoint "POST /api/v1/sections" -Role "ADMIN" -Resp $secBResp -Condition { param($d) [bool]$d.id } -ConditionDesc "id created" | Out-Null
$SecBId = $secBResp.Data.id

# ==============================================================================
# STEP 1: AUTH & USER CREATION (6 roles + lockout + refresh + logout + must-change-password)
# ==============================================================================
$UserPass = "VelanE2E123!"
$Roles = @("ADMIN", "PM", "DESIGNER", "OPERATOR", "QC", "MANAGEMENT")
$Users = @{}
$Tokens = @{}
$RefreshTokens = @{}

foreach ($role in $Roles) {
    $login = "$LowerPfx-" + $role.ToLower()
    $empId = "$Pfx-" + $role
    $sectionIds = New-Object System.Collections.Generic.List[string]
    if ($role -in @("OPERATOR", "QC")) { $sectionIds.Add([string]$SecAId) }
    $uResp = Invoke-Api -Method "POST" -Path "/api/v1/users" -Token $BootToken -Body @{
        name = "$Pfx $role User"
        employeeId = $empId
        departmentId = $DeptId
        email = "$login@velan.local"
        login = $login
        role = $role
        sectionIds = $sectionIds
    }
    Assert-Api -Step "1.CreateUser.$role" -Endpoint "POST /api/v1/users" -Role "ADMIN" -Resp $uResp -Condition { param($d) [bool]$d.user.id -and [bool]$d.temporaryPassword } -ConditionDesc "user+tempPass" | Out-Null
    $Users[$role] = $uResp.Data.user
    $tempPass = $uResp.Data.temporaryPassword

    # Login with temporary password -> mustChangePassword=true
    $l1 = Invoke-Api -Method "POST" -Path "/api/v1/auth/login" -Body @{ login = $login; password = $tempPass }
    Assert-Api -Step "1.LoginTemp.$role" -Endpoint "POST /api/v1/auth/login" -Role $role -Resp $l1 -Condition { param($d) $d.user.mustChangePassword -eq $true } -ConditionDesc "mustChangePassword=true" | Out-Null
    $tempToken = $l1.Data.accessToken

    # Must-change-password gate check (test on ADMIN/PM)
    if ($role -eq "PM") {
        $gateBlocked = Invoke-Api -Method "GET" -Path "/api/v1/dashboard/scope" -Token $tempToken
        Assert-Api -Step "1.MustChangeGate" -Endpoint "GET /api/v1/dashboard/scope" -Role $role -Resp $gateBlocked -ExpectedStatus @(403) -Condition { param($d) $d.code -eq "ERR_PASSWORD_CHANGE_REQUIRED" } -ConditionDesc "ERR_PASSWORD_CHANGE_REQUIRED" | Out-Null
    }

    # Change password -> clears gate
    $cp = Invoke-Api -Method "POST" -Path "/api/v1/auth/change-password" -Token $tempToken -Body @{ currentPassword = $tempPass; newPassword = $UserPass }
    Assert-Api -Step "1.ChangePass.$role" -Endpoint "POST /api/v1/auth/change-password" -Role $role -Resp $cp -Condition { param($d) $d.user.mustChangePassword -eq $false -and [bool]$d.accessToken } -ConditionDesc "gateCleared" | Out-Null
    $Tokens[$role] = $cp.Data.accessToken
    $RefreshTokens[$role] = $cp.Data.refreshToken

    # /me check
    $me = Invoke-Api -Method "GET" -Path "/api/v1/auth/me" -Token $Tokens[$role]
    Assert-Api -Step "1.Me.$role" -Endpoint "GET /api/v1/auth/me" -Role $role -Resp $me -Condition { param($d) $d.user.roles -contains $role } -ConditionDesc "role=$role" | Out-Null
}

# Refresh rotation + token reuse detection + logout on MANAGEMENT disposable session
$ref1 = Invoke-Api -Method "POST" -Path "/api/v1/auth/refresh" -Body @{ refreshToken = $RefreshTokens["MANAGEMENT"] }
Assert-Api -Step "1.RefreshRotate" -Endpoint "POST /api/v1/auth/refresh" -Role "MANAGEMENT" -Resp $ref1 -Condition { param($d) [bool]$d.accessToken -and $d.refreshToken -ne $RefreshTokens["MANAGEMENT"] } -ConditionDesc "rotated" | Out-Null
$ReuseCheck = Invoke-Api -Method "POST" -Path "/api/v1/auth/refresh" -Body @{ refreshToken = $RefreshTokens["MANAGEMENT"] }
Assert-Api -Step "1.RefreshReuseRevoke" -Endpoint "POST /api/v1/auth/refresh" -Role "MANAGEMENT" -Resp $ReuseCheck -ExpectedStatus @(401) -ConditionDesc "401 reuse" | Out-Null

# Re-login MANAGEMENT cleanly, then test logout
$mgmtLogin = Invoke-Api -Method "POST" -Path "/api/v1/auth/login" -Body @{ login = "$LowerPfx-management"; password = $UserPass }
Assert-Api -Step "1.ReLogin.MANAGEMENT" -Endpoint "POST /api/v1/auth/login" -Role "MANAGEMENT" -Resp $mgmtLogin -Condition { param($d) [bool]$d.accessToken } -ConditionDesc "accessToken" | Out-Null
$lo = Invoke-Api -Method "POST" -Path "/api/v1/auth/logout" -Body @{ refreshToken = $mgmtLogin.Data.refreshToken; allSessions = $false }
Assert-Api -Step "1.Logout" -Endpoint "POST /api/v1/auth/logout" -Role "MANAGEMENT" -Resp $lo -ConditionDesc "204" | Out-Null
$afterLo = Invoke-Api -Method "POST" -Path "/api/v1/auth/refresh" -Body @{ refreshToken = $mgmtLogin.Data.refreshToken }
Assert-Api -Step "1.RefreshAfterLogout" -Endpoint "POST /api/v1/auth/refresh" -Role "MANAGEMENT" -Resp $afterLo -ExpectedStatus @(401) -ConditionDesc "401 revoked" | Out-Null

# Re-login MANAGEMENT for rest of run
$mgmtLogin2 = Invoke-Api -Method "POST" -Path "/api/v1/auth/login" -Body @{ login = "$LowerPfx-management"; password = $UserPass }
$Tokens["MANAGEMENT"] = $mgmtLogin2.Data.accessToken
$RefreshTokens["MANAGEMENT"] = $mgmtLogin2.Data.refreshToken

# Wrong-password lockout test on disposable user
$lockUserResp = Invoke-Api -Method "POST" -Path "/api/v1/users" -Token $Tokens["ADMIN"] -Body @{
    name = "$Pfx Lockout Test"
    employeeId = "$Pfx-LOCK"
    departmentId = $DeptId
    login = "$LowerPfx-lock"
    role = "OPERATOR"
    sectionIds = @($SecAId)
}
$lockUserId = $lockUserResp.Data.user.id
$lockTempPass = $lockUserResp.Data.temporaryPassword
for ($attempt = 1; $attempt -le 5; $attempt++) {
    $bad = Invoke-Api -Method "POST" -Path "/api/v1/auth/login" -Body @{ login = "$LowerPfx-lock"; password = "WrongPassword$attempt" }
    Assert-Api -Step "1.LockoutFail.$attempt" -Endpoint "POST /api/v1/auth/login" -Role "ANON" -Resp $bad -ExpectedStatus @(401) -ConditionDesc "401 bad pass" | Out-Null
}
# 6th attempt with CORRECT password must still fail 401 due to lockout
$lockedCheck = Invoke-Api -Method "POST" -Path "/api/v1/auth/login" -Body @{ login = "$LowerPfx-lock"; password = $lockTempPass }
Assert-Api -Step "1.LockedEvenRightPass" -Endpoint "POST /api/v1/auth/login" -Role "ANON" -Resp $lockedCheck -ExpectedStatus @(401) -ConditionDesc "401 locked" | Out-Null
# Admin unlock
$unlockResp = Invoke-Api -Method "POST" -Path "/api/v1/users/$lockUserId/unlock" -Token $Tokens["ADMIN"] -Body @{ reason = "E2E lockout verification unlock" }
Assert-Api -Step "1.UnlockUser" -Endpoint "POST /api/v1/users/{id}/unlock" -Role "ADMIN" -Resp $unlockResp -Condition { param($d) $d.failedLoginCount -eq 0 } -ConditionDesc "unlocked" | Out-Null
$afterUnlock = Invoke-Api -Method "POST" -Path "/api/v1/auth/login" -Body @{ login = "$LowerPfx-lock"; password = $lockTempPass }
Assert-Api -Step "1.LoginAfterUnlock" -Endpoint "POST /api/v1/auth/login" -Role "ANON" -Resp $afterUnlock -Condition { param($d) [bool]$d.accessToken } -ConditionDesc "login ok" | Out-Null

# ==============================================================================
# STEP 2: MASTER DATA (unit, parameter + options, checklist, operation, machine, vendor, user-section access)
# ==============================================================================
$AdminToken = $Tokens["ADMIN"]
$PmToken = $Tokens["PM"]
$DesToken = $Tokens["DESIGNER"]
$OpToken = $Tokens["OPERATOR"]
$QcToken = $Tokens["QC"]
$MgmtToken = $Tokens["MANAGEMENT"]

$unitResp = Invoke-Api -Method "POST" -Path "/api/v1/units" -Token $AdminToken -Body @{ code = "$Pfx-U"; name = "$Pfx Unit" }
Assert-Api -Step "2.UnitCreate" -Endpoint "POST /api/v1/units" -Role "ADMIN" -Resp $unitResp -Condition { param($d) $d.code -eq "$Pfx-U" } -ConditionDesc "unit created" | Out-Null
$UnitCode = $unitResp.Data.code

$paramDynResp = Invoke-Api -Method "POST" -Path "/api/v1/parameters" -Token $AdminToken -Body @{
    code = "$Pfx-PDYN"
    name = "$Pfx Outer Diameter"
    kind = "DYNAMIC"
    dataType = "NUMERIC"
    unit = "mm"
    isOptional = $false
}
Assert-Api -Step "2.ParamDynCreate" -Endpoint "POST /api/v1/parameters" -Role "ADMIN" -Resp $paramDynResp -Condition { param($d) [bool]$d.id } -ConditionDesc "paramDyn" | Out-Null
$ParamDynId = $paramDynResp.Data.id

$paramSelResp = Invoke-Api -Method "POST" -Path "/api/v1/parameters" -Token $AdminToken -Body @{
    code = "$Pfx-PSEL"
    name = "$Pfx Surface Finish"
    kind = "DYNAMIC"
    dataType = "SINGLE_SELECT"
    isOptional = $false
}
Assert-Api -Step "2.ParamSelCreate" -Endpoint "POST /api/v1/parameters" -Role "ADMIN" -Resp $paramSelResp -Condition { param($d) [bool]$d.id } -ConditionDesc "paramSel" | Out-Null
$ParamSelId = $paramSelResp.Data.id

$opt1 = Invoke-Api -Method "POST" -Path "/api/v1/parameters/$ParamSelId/options" -Token $AdminToken -Body @{ code = "$Pfx-OPT1"; label = "Smooth" }
Assert-Api -Step "2.ParamOpt1" -Endpoint "POST /api/v1/parameters/{id}/options" -Role "ADMIN" -Resp $opt1 -Condition { param($d) [bool]$d.id } -ConditionDesc "opt1" | Out-Null
$opt2 = Invoke-Api -Method "POST" -Path "/api/v1/parameters/$ParamSelId/options" -Token $AdminToken -Body @{ code = "$Pfx-OPT2"; label = "Rough" }
Assert-Api -Step "2.ParamOpt2" -Endpoint "POST /api/v1/parameters/{id}/options" -Role "ADMIN" -Resp $opt2 -Condition { param($d) [bool]$d.id } -ConditionDesc "opt2" | Out-Null

$clResp = Invoke-Api -Method "POST" -Path "/api/v1/checklists" -Token $AdminToken -Body @{ code = "$Pfx-CL"; name = "$Pfx Visual Checklist"; description = "E2E checklist" }
Assert-Api -Step "2.ChecklistCreate" -Endpoint "POST /api/v1/checklists" -Role "ADMIN" -Resp $clResp -Condition { param($d) [bool]$d.id } -ConditionDesc "checklist" | Out-Null
$ChecklistId = $clResp.Data.id

$clLink = Invoke-Api -Method "POST" -Path "/api/v1/checklists/$ChecklistId/parameters" -Token $AdminToken -Body @{ parameterId = $ParamSelId }
Assert-Api -Step "2.ChecklistLinkParam" -Endpoint "POST /api/v1/checklists/{id}/parameters" -Role "ADMIN" -Resp $clLink -Condition { param($d) $d.parameterId -eq $ParamSelId } -ConditionDesc "linked" | Out-Null

$machResp = Invoke-Api -Method "POST" -Path "/api/v1/machines" -Token $AdminToken -Body @{ code = "$Pfx-MC1"; name = "$Pfx CNC Lathe 1"; sectionId = $SecAId }
Assert-Api -Step "2.MachineCreate" -Endpoint "POST /api/v1/machines" -Role "ADMIN" -Resp $machResp -Condition { param($d) [bool]$d.id } -ConditionDesc "machine" | Out-Null
$MachineId = $machResp.Data.id

$vendResp = Invoke-Api -Method "POST" -Path "/api/v1/vendors" -Token $AdminToken -Body @{ code = "$Pfx-VEND"; name = "$Pfx Heat Treatment Vendor" }
Assert-Api -Step "2.VendorCreate" -Endpoint "POST /api/v1/vendors" -Role "ADMIN" -Resp $vendResp -Condition { param($d) [bool]$d.id } -ConditionDesc "vendor" | Out-Null
$VendorId = $vendResp.Data.id

$OpDefs = @(
    @{ Key="OP1"; Code="$Pfx-OP1"; Name="$Pfx Turning"; Kind="IN_HOUSE"; Sec=$SecAId },
    @{ Key="OP2"; Code="$Pfx-OP2"; Name="$Pfx Milling"; Kind="IN_HOUSE"; Sec=$SecAId },
    @{ Key="OP3"; Code="$Pfx-OP3"; Name="$Pfx Heat Treat"; Kind="VENDOR"; Sec=$SecAId },
    @{ Key="OP4"; Code="$Pfx-OP4"; Name="$Pfx Final Bench QC"; Kind="QC"; Sec=$SecAId },
    @{ Key="OP5"; Code="$Pfx-OP5"; Name="$Pfx Finish Grind"; Kind="IN_HOUSE"; Sec=$SecAId },
    @{ Key="OPEXT"; Code="$Pfx-OPEXT"; Name="$Pfx Rework Polish"; Kind="IN_HOUSE"; Sec=$SecAId },
    @{ Key="OPSECB"; Code="$Pfx-OPSB"; Name="$Pfx Sec B Op"; Kind="IN_HOUSE"; Sec=$SecBId }
)
$Ops = @{}
foreach ($od in $OpDefs) {
    $opR = Invoke-Api -Method "POST" -Path "/api/v1/operations" -Token $AdminToken -Body @{
        code = $od.Code
        name = $od.Name
        sectionId = $od.Sec
        kind = $od.Kind
    }
    Assert-Api -Step "2.OpCreate.$($od.Key)" -Endpoint "POST /api/v1/operations" -Role "ADMIN" -Resp $opR -Condition { param($d) [bool]$d.id } -ConditionDesc "op $($od.Key)" | Out-Null
    $Ops[$od.Key] = $opR.Data
    # Link dynamic param to all main ops (so operator/QC grids have parameter to fill!)
    $lp = Invoke-Api -Method "POST" -Path "/api/v1/operations/$($opR.Data.id)/parameters" -Token $AdminToken -Body @{ parameterId = $ParamDynId }
    Assert-Api -Step "2.OpLinkParam.$($od.Key)" -Endpoint "POST /api/v1/operations/{id}/parameters" -Role "ADMIN" -Resp $lp -Condition { param($d) $d.parameterId -eq $ParamDynId } -ConditionDesc "param linked" | Out-Null
    if ($od.Kind -eq "IN_HOUSE" -and $od.Sec -eq $SecAId) {
        $lm = Invoke-Api -Method "POST" -Path "/api/v1/operations/$($opR.Data.id)/machines" -Token $AdminToken -Body @{ machineId = $MachineId }
        Assert-Api -Step "2.OpLinkMach.$($od.Key)" -Endpoint "POST /api/v1/operations/{id}/machines" -Role "ADMIN" -Resp $lm -Condition { param($d) $d.machineId -eq $MachineId } -ConditionDesc "machine linked" | Out-Null
    }
}
$lcl = Invoke-Api -Method "POST" -Path "/api/v1/operations/$($Ops['OP1'].id)/checklists" -Token $AdminToken -Body @{ checklistId = $ChecklistId }
Assert-Api -Step "2.OpLinkChecklist" -Endpoint "POST /api/v1/operations/{id}/checklists" -Role "ADMIN" -Resp $lcl -Condition { param($d) $d.checklistId -eq $ChecklistId } -ConditionDesc "cl linked" | Out-Null

# Verify user-section update & read
$usUpdate = Invoke-Api -Method "PUT" -Path "/api/v1/users/$($Users['OPERATOR'].id)/sections" -Token $AdminToken -Body @{ sectionIds = @($SecAId); reason = "E2E section scope assignment" }
Assert-Api -Step "2.UserSectionUpdate" -Endpoint "PUT /api/v1/users/{id}/sections" -Role "ADMIN" -Resp $usUpdate -Condition { param($d) $d.sections.Count -eq 1 -and $d.sections[0].id -eq $SecAId } -ConditionDesc "sectionA" | Out-Null

# ==============================================================================
# STEP 3: PROCESS TEMPLATE (create 5-step flow, activate, clone)
# ==============================================================================
$tplResp = Invoke-Api -Method "POST" -Path "/api/v1/process-templates" -Token $PmToken -Body @{
    code = "$Pfx-TPL5"
    name = "$Pfx 5-Step Flow"
    description = "E2E 5-step template"
    operationIds = @($Ops["OP1"].id, $Ops["OP2"].id, $Ops["OP3"].id, $Ops["OP4"].id, $Ops["OP5"].id)
}
Assert-Api -Step "3.TemplateCreate5" -Endpoint "POST /api/v1/process-templates" -Role "PM" -Resp $tplResp -Condition { param($d) $d.steps.Count -eq 5 -and $d.status -eq "DRAFT" } -ConditionDesc "5 steps DRAFT" | Out-Null
$Tpl5Id = $tplResp.Data.id
$Tpl5Ver = $tplResp.Data.version

$tplAct = Invoke-Api -Method "POST" -Path "/api/v1/process-templates/$Tpl5Id/activate" -Token $PmToken -Body @{ version = $Tpl5Ver }
Assert-Api -Step "3.TemplateActivate5" -Endpoint "POST /api/v1/process-templates/{id}/activate" -Role "PM" -Resp $tplAct -Condition { param($d) $d.status -eq "ACTIVE" -and $d.active -eq $true } -ConditionDesc "ACTIVE" | Out-Null
$Tpl5Ver = $tplAct.Data.version

$tplClone = Invoke-Api -Method "POST" -Path "/api/v1/process-templates/$Tpl5Id/clone" -Token $PmToken -Body @{
    name = "$Pfx 5-Step Flow Clone"
    code = "$Pfx-TPL5-CLN"
    description = "Cloned template"
}
Assert-Api -Step "3.TemplateClone" -Endpoint "POST /api/v1/process-templates/{id}/clone" -Role "PM" -Resp $tplClone -Condition { param($d) $d.status -eq "DRAFT" -and $d.steps.Count -eq 5 } -ConditionDesc "cloned DRAFT" | Out-Null
$TplCloneId = $tplClone.Data.id

# Also create 1-step & 3-step active templates for Completion (Step 11) and PM Op Controls (Step 9)
$tpl1 = Invoke-Api -Method "POST" -Path "/api/v1/process-templates" -Token $PmToken -Body @{
    code = "$Pfx-TPL1"
    name = "$Pfx 1-Step Completion Flow"
    description = "1-step template for completion E2E"
    operationIds = @($Ops["OP1"].id)
}
$Tpl1Id = $tpl1.Data.id
$tpl1Act = Invoke-Api -Method "POST" -Path "/api/v1/process-templates/$Tpl1Id/activate" -Token $PmToken -Body @{ version = $tpl1.Data.version }
Assert-Api -Step "3.Template1Activate" -Endpoint "POST /api/v1/process-templates/{id}/activate" -Role "PM" -Resp $tpl1Act -Condition { param($d) $d.status -eq "ACTIVE" } -ConditionDesc "ACTIVE" | Out-Null

$tpl3 = Invoke-Api -Method "POST" -Path "/api/v1/process-templates" -Token $PmToken -Body @{
    code = "$Pfx-TPL3"
    name = "$Pfx 3-Step Controls Flow"
    description = "3-step template for operation controls E2E"
    operationIds = @($Ops["OP1"].id, $Ops["OP2"].id, $Ops["OP5"].id)
}
$Tpl3Id = $tpl3.Data.id
$tpl3Act = Invoke-Api -Method "POST" -Path "/api/v1/process-templates/$Tpl3Id/activate" -Token $PmToken -Body @{ version = $tpl3.Data.version }
Assert-Api -Step "3.Template3Activate" -Endpoint "POST /api/v1/process-templates/{id}/activate" -Role "PM" -Resp $tpl3Act -Condition { param($d) $d.status -eq "ACTIVE" } -ConditionDesc "ACTIVE" | Out-Null

# Also 2-step (IN_HOUSE + VENDOR) template for clean Vendor DC test
$tpl2V = Invoke-Api -Method "POST" -Path "/api/v1/process-templates" -Token $PmToken -Body @{
    code = "$Pfx-TPL2V"
    name = "$Pfx 2-Step Vendor Flow"
    description = "IN_HOUSE then VENDOR"
    operationIds = @($Ops["OP1"].id, $Ops["OP3"].id)
}
$Tpl2VId = $tpl2V.Data.id
$tpl2VAct = Invoke-Api -Method "POST" -Path "/api/v1/process-templates/$Tpl2VId/activate" -Token $PmToken -Body @{ version = $tpl2V.Data.version }
Assert-Api -Step "3.Template2VActivate" -Endpoint "POST /api/v1/process-templates/{id}/activate" -Role "PM" -Resp $tpl2VAct -Condition { param($d) $d.status -eq "ACTIVE" } -ConditionDesc "ACTIVE" | Out-Null

# ==============================================================================
# STEP 4: ORDERS (PO, SC, products, RM intake FAKE, attention/revision, Excel import, drawing upload/replace/delete)
# ==============================================================================
$poResp = Invoke-Api -Method "POST" -Path "/api/v1/purchase-orders" -Token $PmToken -Body @{ poNumber = "$Pfx-PO-01" }
Assert-Api -Step "4.PoCreate" -Endpoint "POST /api/v1/purchase-orders" -Role "PM" -Resp $poResp -Condition { param($d) [bool]$d.id } -ConditionDesc "PO created" | Out-Null
$PoId = $poResp.Data.id

# Main SC with 2 products (one regular qty=4, one set=true qty=4 -> splits to hm=2, lm=2)
$scResp = Invoke-Api -Method "POST" -Path "/api/v1/size-cards" -Token $PmToken -Body @{
    scNumber = "$Pfx-SC-MAIN"
    poId = $PoId
    confirmCreateNew = $true
    products = @(
        @{ productName = "$Pfx-PROD-FLANGE"; quantity = 4; set = $false },
        @{ productName = "$Pfx-PROD-SPRING"; quantity = 4; set = $true }
    )
}
Assert-Api -Step "4.ScCreateMain" -Endpoint "POST /api/v1/size-cards" -Role "PM" -Resp $scResp -Condition { param($d) $d.products.Count -eq 3 -and $d.status -eq "DRAFT_INTAKE" } -ConditionDesc "3 scProducts (set split)" | Out-Null
$MainScId = $scResp.Data.id
$MainScVer = $scResp.Data.version
$ProdFlange = $scResp.Data.products | Where-Object { $_.productName -like "*FLANGE*" } | Select-Object -First 1
$ProdSpringHm = $scResp.Data.products | Where-Object { $_.productName -like "*hm" } | Select-Object -First 1
$ProdSpringLm = $scResp.Data.products | Where-Object { $_.productName -like "*lm" } | Select-Object -First 1

# Secondary SCs for Completion, Op Controls, and Vendor DC
$scDoneResp = Invoke-Api -Method "POST" -Path "/api/v1/size-cards" -Token $PmToken -Body @{
    scNumber = "$Pfx-SC-DONE"; poId = $PoId; confirmCreateNew = $true
    products = @(@{ productName = "$Pfx-PROD-DONE"; quantity = 2; set = $false })
}
$DoneScId = $scDoneResp.Data.id
$DoneProd = $scDoneResp.Data.products[0]

$scCtrlResp = Invoke-Api -Method "POST" -Path "/api/v1/size-cards" -Token $PmToken -Body @{
    scNumber = "$Pfx-SC-CTRL"; poId = $PoId; confirmCreateNew = $true
    products = @(@{ productName = "$Pfx-PROD-CTRL"; quantity = 2; set = $false })
}
$CtrlScId = $scCtrlResp.Data.id
$CtrlProd = $scCtrlResp.Data.products[0]

$scVendResp = Invoke-Api -Method "POST" -Path "/api/v1/size-cards" -Token $PmToken -Body @{
    scNumber = "$Pfx-SC-VEND"; poId = $PoId; confirmCreateNew = $true
    products = @(@{ productName = "$Pfx-PROD-VEND"; quantity = 2; set = $false })
}
$VendScId = $scVendResp.Data.id
$VendProd = $scVendResp.Data.products[0]

# RM Intake (FAKE mode: manual sync trigger returns 409 SKIPPED_NOT_LIVE when RM_SYNC_MODE=FAKE)
$rmRefresh = Invoke-Api -Method "POST" -Path "/api/v1/admin/integrations/rm/refresh" -Token $AdminToken -Body @{ entityTypes = @("SC", "MATERIAL_ISSUE", "VENDOR_DC") }
Assert-Api -Step "4.RmRefreshFake" -Endpoint "POST /api/v1/admin/integrations/rm/refresh" -Role "ADMIN" -Resp $rmRefresh -ExpectedStatus @(200, 409) -Condition { param($d) $d.outcome -eq "SKIPPED_NOT_LIVE" } -ConditionDesc "SKIPPED_NOT_LIVE (FAKE mode)" | Out-Null

$rmStatus = Invoke-Api -Method "GET" -Path "/api/v1/rm-intake/status" -Token $PmToken
Assert-Api -Step "4.RmIntakeStatus" -Endpoint "GET /api/v1/rm-intake/status" -Role "PM" -Resp $rmStatus -Condition { param($d) $d.intakeEnabled -eq $true } -ConditionDesc "intakeEnabled=true" | Out-Null

$rmAvail = Invoke-Api -Method "GET" -Path "/api/v1/rm-intake/available" -Token $PmToken
Assert-Api -Step "4.RmIntakeAvailable" -Endpoint "GET /api/v1/rm-intake/available" -Role "PM" -Resp $rmAvail -Condition { param($d) $null -ne $d.items } -ConditionDesc "page ok" | Out-Null

$rmAttn = Invoke-Api -Method "GET" -Path "/api/v1/rm-intake/attention" -Token $PmToken
Assert-Api -Step "4.RmAttentionList" -Endpoint "GET /api/v1/rm-intake/attention" -Role "PM" -Resp $rmAttn -Condition { param($d) $null -ne $d.items } -ConditionDesc "page ok" | Out-Null

$rmRev = Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$MainScId/rm-revisions" -Token $PmToken
Assert-Api -Step "4.RmRevisionsList" -Endpoint "GET /api/v1/size-cards/{scId}/rm-revisions" -Role "PM" -Resp $rmRev -Condition { param($d) $null -ne $d.items } -ConditionDesc "page ok" | Out-Null

# Select templates as DESIGNER
$sel1 = Invoke-Api -Method "PUT" -Path "/api/v1/size-cards/$MainScId/products/$($ProdFlange.id)/template" -Token $DesToken -Body @{ templateId = $Tpl5Id; version = $ProdFlange.version; confirmOverwriteDynamicValues = $false }
Assert-Api -Step "4.SelectTpl.MainFlange" -Endpoint "PUT /api/v1/size-cards/{scId}/products/{id}/template" -Role "DESIGNER" -Resp $sel1 -Condition { param($d) $d.selectedTemplate.templateId -eq $Tpl5Id } -ConditionDesc "tpl5 selected" | Out-Null

$selHm = Invoke-Api -Method "PUT" -Path "/api/v1/size-cards/$MainScId/products/$($ProdSpringHm.id)/template" -Token $DesToken -Body @{ templateId = $Tpl1Id; version = $ProdSpringHm.version; confirmOverwriteDynamicValues = $false }
Assert-Api -Step "4.SelectTpl.SpringHm" -Endpoint "PUT /api/v1/size-cards/{scId}/products/{id}/template" -Role "DESIGNER" -Resp $selHm -Condition { param($d) $d.selectedTemplate.templateId -eq $Tpl1Id } -ConditionDesc "tpl1 selected" | Out-Null

$selLm = Invoke-Api -Method "PUT" -Path "/api/v1/size-cards/$MainScId/products/$($ProdSpringLm.id)/template" -Token $DesToken -Body @{ templateId = $Tpl1Id; version = $ProdSpringLm.version; confirmOverwriteDynamicValues = $false }
Assert-Api -Step "4.SelectTpl.SpringLm" -Endpoint "PUT /api/v1/size-cards/{scId}/products/{id}/template" -Role "DESIGNER" -Resp $selLm -Condition { param($d) $d.selectedTemplate.templateId -eq $Tpl1Id } -ConditionDesc "tpl1 selected" | Out-Null

Invoke-Api -Method "PUT" -Path "/api/v1/size-cards/$DoneScId/products/$($DoneProd.id)/template" -Token $DesToken -Body @{ templateId = $Tpl1Id; version = $DoneProd.version; confirmOverwriteDynamicValues = $false } | Out-Null
$selCtrl = Invoke-Api -Method "PUT" -Path "/api/v1/size-cards/$CtrlScId/products/$($CtrlProd.id)/template" -Token $DesToken -Body @{ templateId = $Tpl3Id; version = $CtrlProd.version; confirmOverwriteDynamicValues = $false }
$CtrlTemplateSteps = @($selCtrl.Data.steps | Sort-Object stepOrder)
Invoke-Api -Method "PUT" -Path "/api/v1/size-cards/$VendScId/products/$($VendProd.id)/template" -Token $DesToken -Body @{ templateId = $Tpl2VId; version = $VendProd.version; confirmOverwriteDynamicValues = $false } | Out-Null

# Tolerance Excel import (build 6-column xlsx via poi-ooxml in .m2, preview then commit)
$poiJars = @(
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\apache\poi\poi" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\apache\poi\poi-ooxml" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\apache\poi\poi-ooxml-lite" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\apache\xmlbeans" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\apache\commons\commons-collections4" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\apache\commons\commons-compress" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\apache\commons\commons-math3" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\apache\logging\log4j\log4j-api" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\commons-io" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\commons-codec" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\com\zaxxer\SparseBitSet" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName),
    (Get-ChildItem "$env:USERPROFILE\.m2\repository\org\slf4j\slf4j-api" -Recurse -Filter "*.jar" | Where-Object { $_.Name -notmatch 'sources|javadoc' } | Select-Object -Last 1 -ExpandProperty FullName)
) | Where-Object { $_ }
$poiCp = ($poiJars -join ";")

$xlsxPath = Join-Path $env:TEMP "$Pfx-tolerances.xlsx"
$xlsxGenJava = Join-Path $env:TEMP "velan_e2e_xlsx_gen.java"
[System.IO.File]::WriteAllText($xlsxGenJava, @'
import java.io.*;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
public class velan_e2e_xlsx_gen {
    public static void main(String[] args) throws Exception {
        String outFile = args[0];
        String paramName = args[1];
        try (Workbook wb = new XSSFWorkbook()) {
            Sheet s = wb.createSheet("Dynamic Values");
            String[] hdr = {"Product Code", "Operation Code", "Parameters Name", "Min", "Max", "Target"};
            Row r0 = s.createRow(0);
            for (int i = 0; i < hdr.length; i++) r0.createCell(i).setCellValue(hdr[i]);
            int rowIdx = 1;
            for (int i = 2; i < args.length; i += 2) {
                String prod = args[i];
                String op = args[i + 1];
                Row r = s.createRow(rowIdx++);
                r.createCell(0).setCellValue(prod);
                r.createCell(1).setCellValue(op);
                r.createCell(2).setCellValue(paramName);
                r.createCell(3).setCellValue(9.5);
                r.createCell(4).setCellValue(10.5);
                r.createCell(5).setCellValue(10.0);
            }
            try (FileOutputStream fos = new FileOutputStream(outFile)) {
                wb.write(fos);
            }
        }
    }
}
'@, (New-Object System.Text.UTF8Encoding($false)))

& java -cp $poiCp $xlsxGenJava $xlsxPath "$Pfx Outer Diameter" `
    "$Pfx-PROD-FLANGE" $Ops["OP1"].code `
    "$Pfx-PROD-FLANGE" $Ops["OP2"].code `
    "$Pfx-PROD-FLANGE" $Ops["OP3"].code `
    "$Pfx-PROD-FLANGE" $Ops["OP4"].code `
    "$Pfx-PROD-FLANGE" $Ops["OP5"].code
if ($LASTEXITCODE -ne 0) { throw "Failed to generate E2E tolerance xlsx" }

$xlsxBytes = [System.IO.File]::ReadAllBytes($xlsxPath)
$mpXlsx = New-MultipartBody -FieldName "file" -FileName "$Pfx-tolerances.xlsx" -FileContentType "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -FileBytes $xlsxBytes
$prevResp = Invoke-Api -Method "POST" -Path "/api/v1/dynamic-values/import/preview?scopeType=SC&scopeId=$MainScId" -Token $DesToken -RawBytes $mpXlsx.Bytes -RawContentType "multipart/form-data; boundary=$($mpXlsx.Boundary)"
Assert-Api -Step "4.ExcelPreview" -Endpoint "POST /api/v1/dynamic-values/import/preview" -Role "DESIGNER" -Resp $prevResp -Condition { param($d) $d.summary.validProducts -ge 1 -and [bool]$d.importBatchId } -ConditionDesc "valid preview" | Out-Null

$commitResp = Invoke-Api -Method "POST" -Path "/api/v1/dynamic-values/import/commit" -Token $DesToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-excel-commit" } -Body @{ importBatchId = $prevResp.Data.importBatchId }
Assert-Api -Step "4.ExcelCommit" -Endpoint "POST /api/v1/dynamic-values/import/commit" -Role "DESIGNER" -Resp $commitResp -Condition { param($d) $d.status -eq "COMMITTED" } -ConditionDesc "COMMITTED" | Out-Null

$tolRead = Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$MainScId/products/$($ProdFlange.id)/tolerances" -Token $DesToken
Assert-Api -Step "4.TolerancesRead" -Endpoint "GET /api/v1/size-cards/{scId}/products/{id}/tolerances" -Role "DESIGNER" -Resp $tolRead -Condition { param($d) $d.missingDynamicCount -eq 0 } -ConditionDesc "missingDynamicCount=0" | Out-Null

# Also commit tolerances on DoneSc, CtrlSc, VendSc so operator/QC submit works seamlessly!
$xlsxDonePath = Join-Path $env:TEMP "$Pfx-tol-other.xlsx"
& java -cp $poiCp $xlsxGenJava $xlsxDonePath "$Pfx Outer Diameter" `
    "$Pfx-PROD-DONE" $Ops["OP1"].code `
    "$Pfx-PROD-CTRL" $Ops["OP1"].code `
    "$Pfx-PROD-CTRL" $Ops["OP2"].code `
    "$Pfx-PROD-CTRL" $Ops["OP5"].code `
    "$Pfx-PROD-VEND" $Ops["OP1"].code `
    "$Pfx-PROD-VEND" $Ops["OP3"].code
$mpPoXlsx = New-MultipartBody -FieldName "file" -FileName "$Pfx-tol-other.xlsx" -FileContentType "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" -FileBytes ([System.IO.File]::ReadAllBytes($xlsxDonePath))
$prevPo = Invoke-Api -Method "POST" -Path "/api/v1/dynamic-values/import/preview?scopeType=PO&scopeId=$PoId" -Token $DesToken -RawBytes $mpPoXlsx.Bytes -RawContentType "multipart/form-data; boundary=$($mpPoXlsx.Boundary)"
Invoke-Api -Method "POST" -Path "/api/v1/dynamic-values/import/commit" -Token $DesToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-excel-po-commit" } -Body @{ importBatchId = $prevPo.Data.importBatchId } | Out-Null

# Drawings upload / list / replace / delete (local storage)
$pdfText = "%PDF-1.4`n1 0 obj<</Type/Catalog/Pages 2 0 R>>endobj`n2 0 obj<</Type/Pages/Count 0/Kids[]>>endobj`nxref`n0 3`n0000000000 65535 f `n0000000009 00000 n `n0000000056 00000 n `ntrailer<</Size 3/Root 1 0 R>>`nstartxref`n105`n%%EOF"
$pdfBytes = [System.Text.Encoding]::ASCII.GetBytes($pdfText)
$mpPdf = New-MultipartBody -FieldName "file" -FileName "$Pfx-drg-v1.pdf" -FileContentType "application/pdf" -FileBytes $pdfBytes
$drgUp = Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$MainScId/drawings?scProductId=$($ProdFlange.id)" -Token $DesToken -RawBytes $mpPdf.Bytes -RawContentType "multipart/form-data; boundary=$($mpPdf.Boundary)"
Assert-Api -Step "4.DrawingUpload" -Endpoint "POST /api/v1/size-cards/{scId}/drawings" -Role "DESIGNER" -Resp $drgUp -Condition { param($d) [bool]$d.drawingId -and $d.versionNo -eq 1 } -ConditionDesc "v1 uploaded" | Out-Null
$DrawingId = $drgUp.Data.drawingId

$drgList = Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$MainScId/drawings" -Token $OpToken
Assert-Api -Step "4.DrawingList" -Endpoint "GET /api/v1/size-cards/{scId}/drawings" -Role "OPERATOR" -Resp $drgList -Condition { param($d) @($d).Count -ge 1 } -ConditionDesc "listed" | Out-Null

$mpPdf2 = New-MultipartBody -FieldName "file" -FileName "$Pfx-drg-v2.pdf" -FileContentType "application/pdf" -FileBytes $pdfBytes
$drgRep = Invoke-Api -Method "POST" -Path "/api/v1/drawings/$DrawingId/replace" -Token $DesToken -RawBytes $mpPdf2.Bytes -RawContentType "multipart/form-data; boundary=$($mpPdf2.Boundary)"
Assert-Api -Step "4.DrawingReplace" -Endpoint "POST /api/v1/drawings/{id}/replace" -Role "DESIGNER" -Resp $drgRep -Condition { param($d) $d.versionNo -eq 2 -and $d.isCurrent -eq $true } -ConditionDesc "v2 current" | Out-Null
$DrawingV2Id = $drgRep.Data.drawingId

$drgDel = Invoke-Api -Method "DELETE" -Path "/api/v1/drawings/$DrawingV2Id" -Token $AdminToken -Body @{ reason = "E2E drawing delete verification test" }
Assert-Api -Step "4.DrawingDelete" -Endpoint "DELETE /api/v1/drawings/{id}" -Role "ADMIN" -Resp $drgDel -ConditionDesc "204 deleted" | Out-Null

# ==============================================================================
# STEP 5: TEMPLATE APPLY + PIECE GENERATION + MATERIAL GATE (issue & block)
# ==============================================================================
# Apply-preview & apply on Tpl5 (with same 5 ops so it applies cleanly before start)
$appPrev = Invoke-Api -Method "POST" -Path "/api/v1/process-templates/$Tpl5Id/apply-preview" -Token $PmToken -Body @{ version = $Tpl5Ver; operationIds = @($Ops["OP1"].id, $Ops["OP2"].id, $Ops["OP3"].id, $Ops["OP4"].id, $Ops["OP5"].id) }
Assert-Api -Step "5.TemplateApplyPreview" -Endpoint "POST /api/v1/process-templates/{id}/apply-preview" -Role "PM" -Resp $appPrev -Condition { param($d) [bool]$d.previewToken } -ConditionDesc "previewToken" | Out-Null

$appSave = Invoke-Api -Method "POST" -Path "/api/v1/process-templates/$Tpl5Id/apply" -Token $PmToken -Body @{
    version = $Tpl5Ver
    name = "$Pfx 5-Step Flow"
    description = "E2E 5-step template"
    operationIds = @($Ops["OP1"].id, $Ops["OP2"].id, $Ops["OP3"].id, $Ops["OP4"].id, $Ops["OP5"].id)
    applyToExisting = $true
    previewToken = $appPrev.Data.previewToken
}
Assert-Api -Step "5.TemplateApply" -Endpoint "POST /api/v1/process-templates/{id}/apply" -Role "PM" -Resp $appSave -Condition { param($d) [bool]$d.reportId } -ConditionDesc "report saved" | Out-Null

# Start production -> piece generation (AWAITING_MATERIAL)
$scMainDetailBeforeStart = Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$MainScId" -Token $PmToken
$startMain = Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$MainScId/start" -Token $PmToken -Body @{ version = $scMainDetailBeforeStart.Data.version }
Assert-Api -Step "5.StartProductionMain" -Endpoint "POST /api/v1/size-cards/{scId}/start" -Role "PM" -Resp $startMain -Condition { param($d) $d.status -eq "ACTIVE" } -ConditionDesc "ACTIVE" | Out-Null

$piecesMain = Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$MainScId/products/$($ProdFlange.id)/pieces" -Token $PmToken
Assert-Api -Step "5.PiecesGenerated" -Endpoint "GET /api/v1/size-cards/{scId}/products/{scProductId}/pieces" -Role "PM" -Resp $piecesMain -Condition { param($d) $d.items.Count -eq 4 -and $d.items[0].status -eq "AWAITING_MATERIAL" } -ConditionDesc "4 pieces AWAITING_MATERIAL" | Out-Null

# Material block check: add daily priority entry while AWAITING_MATERIAL -> operator open MUST be blocked (422)
$flangeCands = @((Invoke-Api -Method "GET" -Path "/api/v1/daily-priority/candidates?priorityDate=$TodayIst&operatorId=$($Users['OPERATOR'].id)" -Token $PmToken).Data | Where-Object { $_.scProductId -eq $ProdFlange.id } | Sort-Object stepOrder)
$flangeStep1Id = ($flangeCands | Where-Object { $_.operationCode -eq "$Pfx-OP1" } | Select-Object -First 1).snapshotStepId
$flangeStep2Id = ($flangeCands | Where-Object { $_.operationCode -eq "$Pfx-OP2" } | Select-Object -First 1).snapshotStepId
$flangeStep1OpIds = @()
foreach ($pi in $piecesMain.Data.items) {
    $pd = Invoke-Api -Method "GET" -Path "/api/v1/pieces/$($pi.pieceId)" -Token $PmToken
    $flangeStep1OpIds += ($pd.Data.operations | Where-Object { $_.operationCode -eq "$Pfx-OP1" } | Select-Object -First 1).operationId
}

# Material block check: adding daily priority entry while AWAITING_MATERIAL MUST be blocked (422 AWAITING_MATERIAL)
$dpBlocked = Invoke-Api -Method "POST" -Path "/api/v1/daily-priority/entries" -Token $PmToken -Body @{
    scProductId = $ProdFlange.id
    snapshotStepId = $flangeStep1Id
    operatorId = $Users["OPERATOR"].id
    priorityDate = $TodayIst
    priorityRank = 1
    pmNote = "E2E material block test"
}
Assert-Api -Step "5.MaterialBlockDailyPriority" -Endpoint "POST /api/v1/daily-priority/entries" -Role "PM" -Resp $dpBlocked -ExpectedStatus @(422) -Condition { param($d) $d.message -eq "AWAITING_MATERIAL" } -ConditionDesc "422 AWAITING_MATERIAL" | Out-Null

# Material issue -> unblocks pieces to IN_PRODUCTION!
$matIssue = Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$MainScId/products/$($ProdFlange.id)/material-issued" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-mat-main" } -Body @{ reason = "E2E stores material issued manually" }
Assert-Api -Step "5.MaterialIssueMain" -Endpoint "POST /api/v1/size-cards/{scId}/products/{id}/material-issued" -Role "PM" -Resp $matIssue -Condition { param($d) $d.status -eq "ISSUED" -and $d.unblockedPieces -eq 4 } -ConditionDesc "unblocked=4" | Out-Null

# Now create Daily Priority entry after material is issued
$dpMain = Invoke-Api -Method "POST" -Path "/api/v1/daily-priority/entries" -Token $PmToken -Body @{
    scProductId = $ProdFlange.id
    snapshotStepId = $flangeStep1Id
    operatorId = $Users["OPERATOR"].id
    priorityDate = $TodayIst
    priorityRank = 1
    pmNote = "E2E Main Step 1 priority"
}
Assert-Api -Step "5.DailyPriorityAfterMat" -Endpoint "POST /api/v1/daily-priority/entries" -Role "PM" -Resp $dpMain -Condition { param($d) [bool]$d.id } -ConditionDesc "entry created" | Out-Null
$MainStep1EntryId = $dpMain.Data.id

# Start & issue material for Done and Vend SCs (start CtrlSc only; issue material on CtrlSc after 9.OpResequence)
foreach ($scId in @($DoneScId, $VendScId)) {
    $d = Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$scId" -Token $PmToken
    Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$scId/start" -Token $PmToken -Body @{ version = $d.Data.version } | Out-Null
    $secScProdId = $d.Data.products[0].id
    Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$scId/products/$secScProdId/material-issued" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-mat-$scId" } -Body @{ reason = "E2E material issued for secondary SC" } | Out-Null
}
$ctrlStartGet = Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$CtrlScId" -Token $PmToken
Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$CtrlScId/start" -Token $PmToken -Body @{ version = $ctrlStartGet.Data.version } | Out-Null

# ==============================================================================
# STEP 6: PLANNING (daily priority, operator worklist, waiting queue, schedule, route decision)
# ==============================================================================
$wlOp = Invoke-Api -Method "GET" -Path "/api/v1/worklists/operator?date=$TodayIst" -Token $OpToken
Assert-Api -Step "6.OperatorWorklist" -Endpoint "GET /api/v1/worklists/operator" -Role "OPERATOR" -Resp $wlOp -Condition { param($d) $d.items.Count -eq 4 } -ConditionDesc "4 READY ops" | Out-Null

$board = Invoke-Api -Method "GET" -Path "/api/v1/worklists/board?date=$TodayIst&sectionId=$SecAId" -Token $PmToken
Assert-Api -Step "6.PmBoard" -Endpoint "GET /api/v1/worklists/board" -Role "PM" -Resp $board -Condition { param($d) $d.items.Count -ge 1 } -ConditionDesc "board items" | Out-Null

$wq = Invoke-Api -Method "GET" -Path "/api/v1/pm/waiting-queue?sectionId=$SecAId" -Token $PmToken
Assert-Api -Step "6.WaitingQueueList" -Endpoint "GET /api/v1/pm/waiting-queue" -Role "PM" -Resp $wq -Condition { param($d) @($d).Count -ge 1 } -ConditionDesc "waiting queue populated" | Out-Null

# Route decision on Done SC piece #2 op1 -> VENDOR then back to IN_HOUSE (test route toggle cleanly!)
$donePieces = (Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$DoneScId/products/$($DoneProd.id)/pieces" -Token $PmToken).Data.items
$doneOpIds = @()
foreach ($dp in $donePieces) {
    $det = (Invoke-Api -Method "GET" -Path "/api/v1/pieces/$($dp.pieceId)" -Token $PmToken).Data
    $doneOpIds += ($det.operations | Sort-Object stepOrder | Select-Object -First 1).operationId
}
$routeVendor = Invoke-Api -Method "POST" -Path "/api/v1/pm/piece-operations/$($doneOpIds[1])/route" -Token $PmToken -Body @{ routeType = "VENDOR" }
Assert-Api -Step "6.RouteDecisionVendor" -Endpoint "POST /api/v1/pm/piece-operations/{id}/route" -Role "PM" -Resp $routeVendor -ConditionDesc "set VENDOR" | Out-Null
$routeInHouse = Invoke-Api -Method "POST" -Path "/api/v1/pm/piece-operations/$($doneOpIds[1])/route" -Token $PmToken -Body @{ routeType = "IN_HOUSE" }
Assert-Api -Step "6.RouteDecisionInHouse" -Endpoint "POST /api/v1/pm/piece-operations/{id}/route" -Role "PM" -Resp $routeInHouse -ConditionDesc "set IN_HOUSE" | Out-Null

# Schedule one piece-op on ProdSpringHm (MainSc) via WaitingQueueController (Phase 52) so CtrlSc remains 100% unstarted for Step 9 resequence!
$hmPieces = (Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$MainScId/products/$($ProdSpringHm.id)/pieces" -Token $PmToken).Data.items
$hmPiece0Det = (Invoke-Api -Method "GET" -Path "/api/v1/pieces/$($hmPieces[0].pieceId)" -Token $PmToken).Data
$hmOp1Id = ($hmPiece0Det.operations | Sort-Object stepOrder | Select-Object -First 1).operationId
$schedResp = Invoke-Api -Method "POST" -Path "/api/v1/pm/waiting-queue/schedule" -Token $PmToken -Body @{
    pieceOperationIds = @($hmOp1Id)
    machineId = $MachineId
    operatorId = $Users["OPERATOR"].id
}
Assert-Api -Step "6.WaitingQueueSchedule" -Endpoint "POST /api/v1/pm/waiting-queue/schedule" -Role "PM" -Resp $schedResp -Condition { param($d) $d.scheduledCount -eq 1 } -ConditionDesc "scheduledCount=1" | Out-Null

# ==============================================================================
# STEP 7: EXECUTION (operator bulk open/grid/submit, in-tolerance & out-of-tolerance, QC blind pass & fail)
# ==============================================================================
# Open all 4 pieces of MainSc Step 1 (OP1)
$openOp = Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/open" -Token $OpToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-open-main1" } -Body @{
    entryId = $MainStep1EntryId
    pieceOperationIds = $flangeStep1OpIds
}
Assert-Api -Step "7.OperatorOpenBatch" -Endpoint "POST /api/v1/piece-operations/open" -Role "OPERATOR" -Resp $openOp -Condition { param($d) $d.openedCount -eq 4 } -ConditionDesc "openedCount=4" | Out-Null

$opGrid = Invoke-Api -Method "GET" -Path "/api/v1/piece-operations/grid?entryId=$MainStep1EntryId" -Token $OpToken
Assert-Api -Step "7.OperatorGridGet" -Endpoint "GET /api/v1/piece-operations/grid" -Role "OPERATOR" -Resp $opGrid -Condition { param($d) $d.rows.Count -eq 4 } -ConditionDesc "4 rows" | Out-Null
$opStepParamId = $opGrid.Data.parameters[0].parameterId

# Save grid: piece 0,1,2 in-tolerance (10.0), piece 3 out-of-tolerance (15.0)
$saveRows = @()
for ($idx = 0; $idx -lt $opGrid.Data.rows.Count; $idx++) {
    $r = $opGrid.Data.rows[$idx]
    $val = if ($idx -lt 3) { 10.0 } else { 15.0 }
    $saveRows += @{
        pieceOperationId = $r.pieceOperationId
        version = $r.version
        cells = @(@{ stepParameterId = $opStepParamId; value = $val })
    }
}
$saveOpGrid = Invoke-Api -Method "PUT" -Path "/api/v1/piece-operations/grid" -Token $OpToken -Body @{
    entryId = $MainStep1EntryId
    rows = $saveRows
}
Assert-Api -Step "7.OperatorGridSave" -Endpoint "PUT /api/v1/piece-operations/grid" -Role "OPERATOR" -Resp $saveOpGrid -Condition { param($d) $d.savedRowCount -eq 4 } -ConditionDesc "saved=4" | Out-Null

$submitRefs = @($saveOpGrid.Data.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
$revOp = Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/review" -Token $OpToken -Body @{ entryId = $MainStep1EntryId; pieceOperationIds = @($flangeStep1OpIds) }
Assert-Api -Step "7.OperatorReview" -Endpoint "POST /api/v1/piece-operations/review" -Role "OPERATOR" -Resp $revOp -Condition { param($d) $d.outOfToleranceCount -eq 1 } -ConditionDesc "outOfTol=1" | Out-Null

$subOp = Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/submit" -Token $OpToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-sub-main1" } -Body @{
    entryId = $MainStep1EntryId
    pieceOperations = $submitRefs
}
Assert-Api -Step "7.OperatorSubmitBatch" -Endpoint "POST /api/v1/piece-operations/submit" -Role "OPERATOR" -Resp $subOp -Condition { param($d) $d.submittedCount -eq 4 } -ConditionDesc "submittedCount=4" | Out-Null

# QC blind worklist, open, grid (check blind = no operator values!), submit (3 PASS, 1 FAIL -> piece 3 quarantine!)
$qcWl = Invoke-Api -Method "GET" -Path "/api/v1/worklists/qc?scId=$MainScId" -Token $QcToken
Assert-Api -Step "7.QcWorklist" -Endpoint "GET /api/v1/worklists/qc" -Role "QC" -Resp $qcWl -Condition { param($d) $d.items.Count -eq 4 } -ConditionDesc "4 QC_PENDING" | Out-Null

$qcOpen = Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/open" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-qc-open1" } -Body @{
    scProductId = $ProdFlange.id
    snapshotStepId = $flangeStep1Id
    pieceOperationIds = $flangeStep1OpIds
}
Assert-Api -Step "7.QcOpenBatch" -Endpoint "POST /api/v1/qc/piece-operations/open" -Role "QC" -Resp $qcOpen -Condition { param($d) $d.openedCount -eq 4 } -ConditionDesc "opened=4" | Out-Null

$qcGrid = Invoke-Api -Method "GET" -Path "/api/v1/qc/piece-operations/grid?scProductId=$($ProdFlange.id)&snapshotStepId=$flangeStep1Id" -Token $QcToken
Assert-Api -Step "7.QcGridBlindCheck" -Endpoint "GET /api/v1/qc/piece-operations/grid" -Role "QC" -Resp $qcGrid -Condition { param($d) $d.rows.Count -eq 4 -and $null -eq $d.rows[0].cells[0].valNumeric } -ConditionDesc "blind (null values)" | Out-Null
$qcStepParamId = $qcGrid.Data.parameters[0].parameterId

# Piece 0, 1, 2 -> PASS (10.0); Piece 3 -> FAIL (15.0)
$qcSaveRows = @()
for ($idx = 0; $idx -lt $qcGrid.Data.rows.Count; $idx++) {
    $r = $qcGrid.Data.rows[$idx]
    $val = if ($r.pieceOperationId -eq $flangeStep1OpIds[3]) { 15.0 } else { 10.0 }
    $qcSaveRows += @{
        pieceOperationId = $r.pieceOperationId
        version = $r.version
        cells = @(@{ stepParameterId = $qcStepParamId; value = $val })
    }
}
$qcSave = Invoke-Api -Method "PUT" -Path "/api/v1/qc/piece-operations/grid" -Token $QcToken -Body @{
    scProductId = $ProdFlange.id
    snapshotStepId = $flangeStep1Id
    rows = $qcSaveRows
}
Assert-Api -Step "7.QcGridSave" -Endpoint "PUT /api/v1/qc/piece-operations/grid" -Role "QC" -Resp $qcSave -Condition { param($d) $d.savedRowCount -eq 4 } -ConditionDesc "saved=4" | Out-Null

$qcSubRefs = @($qcSave.Data.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
$qcSub = Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/submit" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-qc-sub1" } -Body @{
    scProductId = $ProdFlange.id
    snapshotStepId = $flangeStep1Id
    pieceOperations = $qcSubRefs
}
Assert-Api -Step "7.QcSubmitBatch" -Endpoint "POST /api/v1/qc/piece-operations/submit" -Role "QC" -Resp $qcSub -Condition { param($d) $d.submittedCount -eq 4 } -ConditionDesc "3 pass + 1 fail" | Out-Null

# Also advance Pieces 0, 1, 2 on Step 2 (OP2) and fail Piece 1 & Piece 2 at Step 2 so we can test EXTRA_PROCESS, RETURN_TO_EARLIER_OPERATION, and REJECT_AND_RESTART!
$step2OpIds = @()
foreach ($pi in $piecesMain.Data.items[0..2]) {
    $pd = (Invoke-Api -Method "GET" -Path "/api/v1/pieces/$($pi.pieceId)" -Token $PmToken).Data
    $step2OpIds += ($pd.operations | Where-Object { $_.operationCode -eq "$Pfx-OP2" } | Select-Object -First 1).operationId
}
$dpStep2 = (Invoke-Api -Method "POST" -Path "/api/v1/daily-priority/entries" -Token $PmToken -Body @{
    scProductId = $ProdFlange.id; snapshotStepId = $flangeStep2Id; operatorId = $Users["OPERATOR"].id; priorityDate = $TodayIst; priorityRank = 2
}).Data.id
$opOpen2 = (Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/open" -Token $OpToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-open-s2" } -Body @{ entryId = $dpStep2; pieceOperationIds = $step2OpIds }).Data
$opGrid2 = (Invoke-Api -Method "GET" -Path "/api/v1/piece-operations/grid?entryId=$dpStep2" -Token $OpToken).Data
$sp2Id = $opGrid2.parameters[0].parameterId
$s2Save = (Invoke-Api -Method "PUT" -Path "/api/v1/piece-operations/grid" -Token $OpToken -Body @{
    entryId = $dpStep2
    rows = @($opGrid2.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version; cells = @(@{ stepParameterId = $sp2Id; value = 10.0 }) } })
}).Data
Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/submit" -Token $OpToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-sub-s2" } -Body @{
    entryId = $dpStep2; pieceOperations = @($s2Save.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
} | Out-Null
# QC Fail Piece 1 & Piece 2 at Step 2, Pass Piece 0 at Step 2 (so Piece 0 advances to Step 3 VENDOR!)
Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/open" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-qc-open-s2" } -Body @{ scProductId = $ProdFlange.id; snapshotStepId = $flangeStep2Id; pieceOperationIds = $step2OpIds } | Out-Null
$qcGrid2 = (Invoke-Api -Method "GET" -Path "/api/v1/qc/piece-operations/grid?scProductId=$($ProdFlange.id)&snapshotStepId=$flangeStep2Id" -Token $QcToken).Data
$qcSp2Id = $qcGrid2.parameters[0].parameterId
$qcSave2 = (Invoke-Api -Method "PUT" -Path "/api/v1/qc/piece-operations/grid" -Token $QcToken -Body @{
    scProductId = $ProdFlange.id; snapshotStepId = $flangeStep2Id
    rows = @($qcGrid2.rows | ForEach-Object {
        $v = if ($_.pieceOperationId -eq $step2OpIds[0]) { 10.0 } else { 22.0 }
        @{ pieceOperationId = $_.pieceOperationId; version = $_.version; cells = @(@{ stepParameterId = $qcSp2Id; value = $v }) }
    })
}).Data
Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/submit" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-qc-sub-s2" } -Body @{
    scProductId = $ProdFlange.id; snapshotStepId = $flangeStep2Id
    pieceOperations = @($qcSave2.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
} | Out-Null

# ==============================================================================
# STEP 8: EXCEPTIONS (quarantine, NCR, disposition: EXTRA_PROCESS, RETURN, REJECT_AND_RESTART + replacement release)
# ==============================================================================
$excListResp = Invoke-Api -Method "GET" -Path "/api/v1/qc/exceptions?scId=$MainScId" -Token $PmToken
Assert-Api -Step "8.ExceptionsList" -Endpoint "GET /api/v1/qc/exceptions" -Role "PM" -Resp $excListResp -Condition { param($d) @($d).Count -eq 3 } -ConditionDesc "3 quarantined exceptions" | Out-Null

$excByPiece = @{}
foreach ($e in $excListResp.Data) { $excByPiece[$e.pieceId] = $e }

# Exception on Piece 3 (failed at Step 1): REJECT_AND_RESTART -> replacement piece -> release
$excScrap = $excByPiece[$piecesMain.Data.items[3].pieceId]
$dispScrap = Invoke-Api -Method "POST" -Path "/api/v1/qc/exceptions/$($excScrap.exceptionId)/disposition" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-disp-scrap" } -Body @{
    disposition = "REJECT_AND_RESTART"; reason = "E2E dimension irreparably undersize"; expectedVersion = $excScrap.version
}
Assert-Api -Step "8.Disp.RejectAndRestart" -Endpoint "POST /api/v1/qc/exceptions/{id}/disposition" -Role "PM" -Resp $dispScrap -Condition { param($d) $d.disposition -eq "REJECT_AND_RESTART" } -ConditionDesc "decided" | Out-Null

$execScrap = Invoke-Api -Method "POST" -Path "/api/v1/qc/exceptions/$($excScrap.exceptionId)/execute" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-exec-scrap" } -Body @{
    executionType = "REJECT_AND_RESTART"; expectedVersion = $dispScrap.Data.version
}
Assert-Api -Step "8.Exec.RejectAndRestart" -Endpoint "POST /api/v1/qc/exceptions/{id}/execute" -Role "PM" -Resp $execScrap -Condition { param($d) [bool]$d.replacementPieceId } -ConditionDesc "replacement spawned" | Out-Null
$ReplPieceId = $execScrap.Data.replacementPieceId

$awaitRepl = Invoke-Api -Method "GET" -Path "/api/v1/qc/exceptions/awaiting-replacement-release?scId=$MainScId" -Token $PmToken
Assert-Api -Step "8.AwaitingReplList" -Endpoint "GET /api/v1/qc/exceptions/awaiting-replacement-release" -Role "PM" -Resp $awaitRepl -Condition { param($d) $d.items.Count -ge 1 } -ConditionDesc "awaiting release" | Out-Null

$relRepl = Invoke-Api -Method "POST" -Path "/api/v1/qc/replacements/$ReplPieceId/release" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-rel-repl" } -Body @{ note = "E2E replacement material verified and released" }
Assert-Api -Step "8.ReplacementRelease" -Endpoint "POST /api/v1/qc/replacements/{pieceId}/release" -Role "PM" -Resp $relRepl -Condition { param($d) [bool]$d.readiedPieceOperationId } -ConditionDesc "released to op1 READY" | Out-Null

# Exception on Piece 1 (failed at Step 2): EXTRA_PROCESS
$excExtra = $excByPiece[$piecesMain.Data.items[1].pieceId]
$dispExtra = Invoke-Api -Method "POST" -Path "/api/v1/qc/exceptions/$($excExtra.exceptionId)/disposition" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-disp-extra" } -Body @{
    disposition = "EXTRA_PROCESS"; reason = "E2E needs extra polishing pass"; expectedVersion = $excExtra.version
}
$execExtra = Invoke-Api -Method "POST" -Path "/api/v1/qc/exceptions/$($excExtra.exceptionId)/execute" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-exec-extra" } -Body @{
    executionType = "EXTRA_PROCESS"; extraOperationId = $Ops["OPEXT"].id; instructions = "Polish 0.05mm"; expectedVersion = $dispExtra.Data.version
    dynamicLimits = @(@{ parameterId = $ParamDynId; minValue = 9.5; maxValue = 10.5; targetValue = 10.0 })
}
Assert-Api -Step "8.Exec.ExtraProcess" -Endpoint "POST /api/v1/qc/exceptions/{id}/execute" -Role "PM" -Resp $execExtra -Condition { param($d) [bool]$d.extraStepId -and [bool]$d.createdPieceOperationId } -ConditionDesc "extra step created" | Out-Null

# Exception on Piece 2 (failed at Step 2): RETURN to Step 1
$excRet = $excByPiece[$piecesMain.Data.items[2].pieceId]
$dispRet = Invoke-Api -Method "POST" -Path "/api/v1/qc/exceptions/$($excRet.exceptionId)/disposition" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-disp-ret" } -Body @{
    disposition = "RETURN"; reason = "E2E return to turning step 1"; expectedVersion = $excRet.version
}
$execRet = Invoke-Api -Method "POST" -Path "/api/v1/qc/exceptions/$($excRet.exceptionId)/execute" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-exec-ret" } -Body @{
    executionType = "RETURN"; targetSnapshotStepId = $flangeStep1Id; instructions = "Re-turn OD"; expectedVersion = $dispRet.Data.version
}
Assert-Api -Step "8.Exec.ReturnToEarlier" -Endpoint "POST /api/v1/qc/exceptions/{id}/execute" -Role "PM" -Resp $execRet -Condition { param($d) $d.executionType -eq "RETURN" -and $d.status -eq "EXECUTED" } -ConditionDesc "rework executed" | Out-Null

# ==============================================================================
# STEP 9: PM OPERATION CONTROLS (bypass, reopen, add ad-hoc, resequence on CtrlSc)
# ==============================================================================
$ctrlPieces = (Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$CtrlScId/products/$($CtrlProd.id)/pieces" -Token $PmToken).Data.items
$ctrlDet = (Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$CtrlScId" -Token $PmToken).Data
$ctrlScProdId = $ctrlDet.products[0].id

# Resequence unstarted steps on CtrlSc (requires all 5 product-level steps: RM_RECEIVE, MATERIAL_ISSUE, OP1, OP2, OP5)
$ctrlAllStepIds = @($CtrlTemplateSteps | ForEach-Object { $_.id })
$reseq = Invoke-Api -Method "PUT" -Path "/api/v1/sc-products/$ctrlScProdId/operation-sequence" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-reseq" } -Body @{
    orderedStepIds = @($ctrlAllStepIds[0], $ctrlAllStepIds[1], $ctrlAllStepIds[3], $ctrlAllStepIds[2], $ctrlAllStepIds[4])
    reason = "E2E resequence unstarted operations"
}
Assert-Api -Step "9.OpResequence" -Endpoint "PUT /api/v1/sc-products/{id}/operation-sequence" -Role "PM" -Resp $reseq -Condition { param($d) $d.controlType -eq "RESEQUENCE" } -ConditionDesc "RESEQUENCE" | Out-Null

# Now issue material on CtrlSc so pieces unblock to IN_PRODUCTION for Add/Bypass/Reopen
Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$CtrlScId/products/$ctrlScProdId/material-issued" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-mat-$CtrlScId" } -Body @{ reason = "E2E material issued after resequence" } | Out-Null

# Add ad-hoc operation on piece 1 of CtrlSc (exactly one scope: pieceIds OR scProductId)
$addOp = Invoke-Api -Method "POST" -Path "/api/v1/operations/add" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-op-add" } -Body @{
    pieceIds = @($ctrlPieces[1].pieceId)
    insertPosition = 4
    masterOperationId = $Ops["OPEXT"].id
    dynamicParameters = @(@{ parameterId = $ParamDynId; minValue = 9.5; maxValue = 10.5; targetValue = 10.0 })
    reason = "E2E ad-hoc operation insertion"
}
Assert-Api -Step "9.OpAdd" -Endpoint "POST /api/v1/operations/add" -Role "PM" -Resp $addOp -Condition { param($d) $d.affectedPieceCount -eq 1 } -ConditionDesc "added" | Out-Null

# Bypass first operation of CtrlSc (exactly one scope: scProductId + snapshotStepId)
$ctrlP1After = (Invoke-Api -Method "GET" -Path "/api/v1/pieces/$($ctrlPieces[1].pieceId)" -Token $PmToken).Data
$readyOpCtrl = $ctrlP1After.operations | Where-Object { $_.status -eq "READY" } | Select-Object -First 1
$readyCtrlStepId = ($CtrlTemplateSteps | Where-Object { $_.operationCode -eq $readyOpCtrl.operationCode } | Select-Object -First 1).id
$bypassResp = Invoke-Api -Method "POST" -Path "/api/v1/operations/bypass" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-op-bypass" } -Body @{
    scProductId = $ctrlScProdId
    snapshotStepId = $readyCtrlStepId
    reason = "E2E bypass verification on READY step"
}
Assert-Api -Step "9.OpBypass" -Endpoint "POST /api/v1/operations/bypass" -Role "PM" -Resp $bypassResp -Condition { param($d) $d.affectedPieceCount -ge 1 } -ConditionDesc "bypassed" | Out-Null

# Reopen that bypassed operation
$reopenResp = Invoke-Api -Method "POST" -Path "/api/v1/operations/reopen" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-op-reopen" } -Body @{
    scProductId = $ctrlScProdId
    snapshotStepId = $readyCtrlStepId
    reason = "E2E reopen verification on BYPASSED step"
}
Assert-Api -Step "9.OpReopen" -Endpoint "POST /api/v1/operations/reopen" -Role "PM" -Resp $reopenResp -Condition { param($d) $d.affectedPieceCount -ge 1 } -ConditionDesc "reopened" | Out-Null

# ==============================================================================
# STEP 10: VENDOR DC (create, quantity-blocking, send, return inward, return QC, attention)
# ==============================================================================
$vendPieces = (Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$VendScId/products/$($VendProd.id)/pieces" -Token $PmToken).Data.items
$vendCands = @((Invoke-Api -Method "GET" -Path "/api/v1/daily-priority/candidates?priorityDate=$TodayIst&operatorId=$($Users['OPERATOR'].id)" -Token $PmToken).Data | Where-Object { $_.scProductId -eq $VendProd.id } | Sort-Object stepOrder)
$vendStep1Id = ($vendCands | Where-Object { $_.operationCode -eq "$Pfx-OP1" } | Select-Object -First 1).snapshotStepId
$vendStep2Id = ($vendCands | Where-Object { $_.operationCode -eq "$Pfx-OP3" } | Select-Object -First 1).snapshotStepId

# Quantity blocking: try creating DC with quantitySent = 10 (only 2 eligible pieces) -> 422
$dcOver = Invoke-Api -Method "POST" -Path "/api/v1/vendor-dcs" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-dc-over" } -Body @{
    scId = $VendScId; scProductId = $VendProd.id; snapshotStepId = $vendStep2Id; vendorId = $VendorId; dcNumber = "$Pfx-DC-OVER"; quantitySent = 10
}
Assert-Api -Step "10.VendorDcQtyBlock" -Endpoint "POST /api/v1/vendor-dcs" -Role "PM" -Resp $dcOver -ExpectedStatus @(409, 422) -ConditionDesc "409/422 over-qty blocked" | Out-Null

# Create valid DC for qty 2
$dcCreate = Invoke-Api -Method "POST" -Path "/api/v1/vendor-dcs" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-dc-1" } -Body @{
    scId = $VendScId; scProductId = $VendProd.id; snapshotStepId = $vendStep2Id; vendorId = $VendorId; dcNumber = "$Pfx-DC-001"; quantitySent = 2
}
Assert-Api -Step "10.VendorDcCreate" -Endpoint "POST /api/v1/vendor-dcs" -Role "PM" -Resp $dcCreate -Condition { param($d) [bool]$d.id -and $d.status -eq "OPEN" } -ConditionDesc "OPEN" | Out-Null
$DcId = $dcCreate.Data.id

# Verify ADMIN can list vendor DCs (V059 fix!)
$dcListAdmin = Invoke-Api -Method "GET" -Path "/api/v1/vendor-dcs?scId=$VendScId" -Token $AdminToken
Assert-Api -Step "10.VendorDcListAdmin" -Endpoint "GET /api/v1/vendor-dcs" -Role "ADMIN" -Resp $dcListAdmin -Condition { param($d) $d.items.Count -ge 1 } -ConditionDesc "ADMIN 200 V059" | Out-Null

# Complete step 1 (IN_HOUSE) for vendPieces so they are ready for return QC after inward
$vendStep1OpIds = @()
foreach ($vp in $vendPieces) {
    $d = (Invoke-Api -Method "GET" -Path "/api/v1/pieces/$($vp.pieceId)" -Token $PmToken).Data
    $vendStep1OpIds += ($d.operations | Where-Object { $_.operationCode -eq "$Pfx-OP1" } | Select-Object -First 1).operationId
}
$dpVend1 = (Invoke-Api -Method "POST" -Path "/api/v1/daily-priority/entries" -Token $PmToken -Body @{
    scProductId = $VendProd.id; snapshotStepId = $vendStep1Id; operatorId = $Users["OPERATOR"].id; priorityDate = $TodayIst; priorityRank = 3
}).Data.id
Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/open" -Token $OpToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-v-open" } -Body @{ entryId = $dpVend1; pieceOperationIds = $vendStep1OpIds } | Out-Null
$vg = (Invoke-Api -Method "GET" -Path "/api/v1/piece-operations/grid?entryId=$dpVend1" -Token $OpToken).Data
$vSave = (Invoke-Api -Method "PUT" -Path "/api/v1/piece-operations/grid" -Token $OpToken -Body @{
    entryId = $dpVend1
    rows = @($vg.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version; cells = @(@{ stepParameterId = $vg.parameters[0].parameterId; value = 10.0 }) } })
}).Data
Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/submit" -Token $OpToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-v-sub" } -Body @{
    entryId = $dpVend1; pieceOperations = @($vSave.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
} | Out-Null
Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/open" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-v-qcopen" } -Body @{ scProductId = $VendProd.id; snapshotStepId = $vendStep1Id; pieceOperationIds = $vendStep1OpIds } | Out-Null
$vqg = (Invoke-Api -Method "GET" -Path "/api/v1/qc/piece-operations/grid?scProductId=$($VendProd.id)&snapshotStepId=$vendStep1Id" -Token $QcToken).Data
$vqSave = (Invoke-Api -Method "PUT" -Path "/api/v1/qc/piece-operations/grid" -Token $QcToken -Body @{
    scProductId = $VendProd.id; snapshotStepId = $vendStep1Id
    rows = @($vqg.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version; cells = @(@{ stepParameterId = $vqg.parameters[0].parameterId; value = 10.0 }) } })
}).Data
Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/submit" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-v-qcsub" } -Body @{
    scProductId = $VendProd.id; snapshotStepId = $vendStep1Id
    pieceOperations = @($vqSave.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
} | Out-Null

# Inward candidates + partial inward (1 piece) + full inward (2nd piece) -> QC_PENDING
$candResp = Invoke-Api -Method "GET" -Path "/api/v1/vendor-dcs/$DcId/inward-candidates" -Token $QcToken
Assert-Api -Step "10.VendorInwardCandidates" -Endpoint "GET /api/v1/vendor-dcs/{id}/inward-candidates" -Role "QC" -Resp $candResp -Condition { param($d) $d.candidates.Count -eq 2 } -ConditionDesc "2 candidates" | Out-Null

$inward1 = Invoke-Api -Method "POST" -Path "/api/v1/vendor-dcs/$DcId/inward" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-inw-1" } -Body @{ pieceIds = @($vendPieces[0].pieceId) }
Assert-Api -Step "10.VendorInwardPartial" -Endpoint "POST /api/v1/vendor-dcs/{id}/inward" -Role "QC" -Resp $inward1 -Condition { param($d) $d.status -eq "PARTIAL" -and $d.quantityReceived -eq 1 } -ConditionDesc "PARTIAL (1/2)" | Out-Null

$inward2 = Invoke-Api -Method "POST" -Path "/api/v1/vendor-dcs/$DcId/inward" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-inw-2" } -Body @{ pieceIds = @($vendPieces[1].pieceId) }
Assert-Api -Step "10.VendorInwardReceived" -Endpoint "POST /api/v1/vendor-dcs/{id}/inward" -Role "QC" -Resp $inward2 -Condition { param($d) $d.status -eq "RECEIVED" -and $d.quantityReceived -eq 2 } -ConditionDesc "RECEIVED (2/2)" | Out-Null

# Return QC on Vendor Step 2!
$vendStep2OpIds = @()
foreach ($vp in $vendPieces) {
    $d = (Invoke-Api -Method "GET" -Path "/api/v1/pieces/$($vp.pieceId)" -Token $PmToken).Data
    $vendStep2OpIds += ($d.operations | Where-Object { $_.operationCode -eq "$Pfx-OP3" } | Select-Object -First 1).operationId
}
$vqcOpen2 = Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/open" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-vqc2-open" } -Body @{
    scProductId = $VendProd.id; snapshotStepId = $vendStep2Id; pieceOperationIds = $vendStep2OpIds
}
Assert-Api -Step "10.VendorReturnQcOpen" -Endpoint "POST /api/v1/qc/piece-operations/open" -Role "QC" -Resp $vqcOpen2 -Condition { param($d) $d.openedCount -eq 2 } -ConditionDesc "opened=2" | Out-Null
$vqcGrid2 = (Invoke-Api -Method "GET" -Path "/api/v1/qc/piece-operations/grid?scProductId=$($VendProd.id)&snapshotStepId=$vendStep2Id" -Token $QcToken).Data
$vqcSave2 = (Invoke-Api -Method "PUT" -Path "/api/v1/qc/piece-operations/grid" -Token $QcToken -Body @{
    scProductId = $VendProd.id; snapshotStepId = $vendStep2Id
    rows = @($vqcGrid2.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version; cells = @(@{ stepParameterId = $vqcGrid2.parameters[0].parameterId; value = 10.0 }) } })
}).Data
$vqcSub2 = Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/submit" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-vqc2-sub" } -Body @{
    scProductId = $VendProd.id; snapshotStepId = $vendStep2Id
    pieceOperations = @($vqcSave2.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
}
Assert-Api -Step "10.VendorReturnQcPass" -Endpoint "POST /api/v1/qc/piece-operations/submit" -Role "QC" -Resp $vqcSub2 -Condition { param($d) $d.submittedCount -eq 2 } -ConditionDesc "vendor return QC passed" | Out-Null

# Vendor attention endpoint check (and resolve if RM attention item exists)
$vendAttn = Invoke-Api -Method "GET" -Path "/api/v1/vendor-dcs/attention" -Token $PmToken
Assert-Api -Step "10.VendorAttention" -Endpoint "GET /api/v1/vendor-dcs/attention" -Role "PM" -Resp $vendAttn -Condition { param($d) $null -ne $d } -ConditionDesc "attention payload" | Out-Null

# ==============================================================================
# STEP 11: COMPLETION (RM-driven Option B auto-Packed/Delivered + C-1 disabled check)
# ==============================================================================
$doneStep1Id = ((Invoke-Api -Method "GET" -Path "/api/v1/daily-priority/candidates?priorityDate=$TodayIst&operatorId=$($Users['OPERATOR'].id)" -Token $PmToken).Data | Where-Object { $_.scProductId -eq $DoneProd.id } | Sort-Object stepOrder | Select-Object -First 1).snapshotStepId
$dpDone = (Invoke-Api -Method "POST" -Path "/api/v1/daily-priority/entries" -Token $PmToken -Body @{
    scProductId = $DoneProd.id; snapshotStepId = $doneStep1Id; operatorId = $Users["OPERATOR"].id; priorityDate = $TodayIst; priorityRank = 4
}).Data.id
Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/open" -Token $OpToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-done-open" } -Body @{ entryId = $dpDone; pieceOperationIds = $doneOpIds } | Out-Null
$dg = (Invoke-Api -Method "GET" -Path "/api/v1/piece-operations/grid?entryId=$dpDone" -Token $OpToken).Data
$dSave = (Invoke-Api -Method "PUT" -Path "/api/v1/piece-operations/grid" -Token $OpToken -Body @{
    entryId = $dpDone
    rows = @($dg.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version; cells = @(@{ stepParameterId = $dg.parameters[0].parameterId; value = 10.0 }) } })
}).Data
Invoke-Api -Method "POST" -Path "/api/v1/piece-operations/submit" -Token $OpToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-done-sub" } -Body @{
    entryId = $dpDone; pieceOperations = @($dSave.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
} | Out-Null
Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/open" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-done-qcopen" } -Body @{ scProductId = $DoneProd.id; snapshotStepId = $doneStep1Id; pieceOperationIds = $doneOpIds } | Out-Null
$dqg = (Invoke-Api -Method "GET" -Path "/api/v1/qc/piece-operations/grid?scProductId=$($DoneProd.id)&snapshotStepId=$doneStep1Id" -Token $QcToken).Data
$dqSave = (Invoke-Api -Method "PUT" -Path "/api/v1/qc/piece-operations/grid" -Token $QcToken -Body @{
    scProductId = $DoneProd.id; snapshotStepId = $doneStep1Id
    rows = @($dqg.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version; cells = @(@{ stepParameterId = $dqg.parameters[0].parameterId; value = 10.0 }) } })
}).Data
Invoke-Api -Method "POST" -Path "/api/v1/qc/piece-operations/submit" -Token $QcToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-done-qcsub" } -Body @{
    scProductId = $DoneProd.id; snapshotStepId = $doneStep1Id
    pieceOperations = @($dqSave.rows | ForEach-Object { @{ pieceOperationId = $_.pieceOperationId; version = $_.version } })
} | Out-Null

# Check Option B completion: DoneSc & VendSc should both be DELIVERED!
$compOverview = Invoke-Api -Method "GET" -Path "/api/v1/completion/read/sc/$DoneScId/overview" -Token $PmToken
Assert-Api -Step "11.CompletionOverview" -Endpoint "GET /api/v1/completion/read/sc/{scId}/overview" -Role "PM" -Resp $compOverview -Condition { param($d) $d.overview.lifecycleStage -eq "DELIVERED" -and $d.products[0].completedPieces -eq 2 -and $d.products[0].pendingPieces -eq 0 } -ConditionDesc "COMPLETED & DELIVERED" | Out-Null

$compSc = Invoke-Api -Method "GET" -Path "/api/v1/completion/sc/$DoneScId" -Token $PmToken
Assert-Api -Step "11.ScCompletionRead" -Endpoint "GET /api/v1/completion/sc/{scId}" -Role "PM" -Resp $compSc -Condition { param($d) $d.overview.lifecycleStage -eq "DELIVERED" } -ConditionDesc "DELIVERED" | Out-Null

# C-1 manual fulfilment endpoints MUST remain disabled (404)
foreach ($c1Ep in @(
    @{ M="GET"; P="/api/v1/packing/sc/$DoneScId" },
    @{ M="POST"; P="/api/v1/dispatch/sc/$DoneScId" },
    @{ M="POST"; P="/api/v1/delivery/sc/$DoneScId" },
    @{ M="POST"; P="/api/v1/final-qc/sc/$DoneScId" },
    @{ M="POST"; P="/api/v1/completion/sets/sc/$DoneScId" }
)) {
    $r = Invoke-Api -Method $c1Ep.M -Path $c1Ep.P -Token $AdminToken
    Assert-Api -Step "11.C1Disabled" -Endpoint "$($c1Ep.M) $($c1Ep.P)" -Role "ADMIN" -Resp $r -ExpectedStatus @(404, 403) -ConditionDesc "C-1 disabled" | Out-Null
}

# ==============================================================================
# STEP 12: DASHBOARD (all 7 endpoints per role, enforcing DashboardScopeResolver sections)
# ==============================================================================
$RoleDashSections = @{}
foreach ($role in $Roles) {
    $scR = Invoke-Api -Method "GET" -Path "/api/v1/dashboard/scope" -Token $Tokens[$role]
    $set = New-Object System.Collections.Generic.HashSet[string]
    if ($scR.Ok -and $scR.Data.data.allowedSections) {
        foreach ($s in $scR.Data.data.allowedSections) { [void]$set.Add([string]$s) }
    }
    $RoleDashSections[$role] = $set
}

$DashEndpoints = @(
    @{ Path="/api/v1/dashboard/scope"; Required=@() },
    @{ Path="/api/v1/dashboard/shop-floor"; Required=@("SHOP_FLOOR", "OPERATOR_WORK") },
    @{ Path="/api/v1/dashboard/vendor"; Required=@("VENDOR") },
    @{ Path="/api/v1/dashboard/quality"; Required=@("QUALITY") },
    @{ Path="/api/v1/dashboard/sc-progress"; Required=@("SC_PROGRESS") },
    @{ Path="/api/v1/dashboard/summary"; Required=@() },
    @{ Path="/api/v1/dashboard/drilldown/pieces?scId=$MainScId&productId=$($ProdFlange.id)"; Required=@() }
)
foreach ($role in $Roles) {
    $allowedSet = $RoleDashSections[$role]
    foreach ($dep in $DashEndpoints) {
        $dr = Invoke-Api -Method "GET" -Path $dep.Path -Token $Tokens[$role]
        $expectAllow = ($dep.Required.Count -eq 0)
        foreach ($reqSec in $dep.Required) { if ($allowedSet.Contains($reqSec)) { $expectAllow = $true } }
        if ($expectAllow) {
            Assert-Api -Step "12.Dashboard" -Endpoint "GET $($dep.Path)" -Role $role -Resp $dr -Condition { param($d) $null -ne $d.data } -ConditionDesc "data present" | Out-Null
        } else {
            Assert-Api -Step "12.Dashboard" -Endpoint "GET $($dep.Path)" -Role $role -Resp $dr -ExpectedStatus @(403) -ConditionDesc "403 out-of-scope" | Out-Null
        }
    }
}

# ==============================================================================
# STEP 13: REPORTS & NOTIFICATIONS (export, daily, inbox, SSE, policy, email admin)
# ==============================================================================
$repExpPm = Invoke-Api -Method "GET" -Path "/api/v1/reports/export" -Token $PmToken
Assert-Api -Step "13.ReportExport.PM" -Endpoint "GET /api/v1/reports/export" -Role "PM" -Resp $repExpPm -ConditionDesc "200 xlsx" | Out-Null

$repDailyTrig = Invoke-Api -Method "POST" -Path "/api/v1/reports/daily/$TodayIst/trigger" -Token $AdminToken
Assert-Api -Step "13.ReportDailyTrigger" -Endpoint "POST /api/v1/reports/daily/{date}/trigger" -Role "ADMIN" -Resp $repDailyTrig -Condition { param($d) $d.reportDate -eq $TodayIst } -ConditionDesc "triggered" | Out-Null

$repDailyList = Invoke-Api -Method "GET" -Path "/api/v1/reports/daily" -Token $MgmtToken
Assert-Api -Step "13.ReportDailyList.MGMT" -Endpoint "GET /api/v1/reports/daily" -Role "MANAGEMENT" -Resp $repDailyList -Condition { param($d) @($d).Count -ge 1 } -ConditionDesc "daily runs listed" | Out-Null

$repDailyDl = Invoke-Api -Method "GET" -Path "/api/v1/reports/daily/$TodayIst/download" -Token $MgmtToken
Assert-Api -Step "13.ReportDailyDownload.MGMT" -Endpoint "GET /api/v1/reports/daily/{date}/download" -Role "MANAGEMENT" -Resp $repDailyDl -ConditionDesc "200 xlsx" | Out-Null

# Notifications inbox
$notifList = Invoke-Api -Method "GET" -Path "/api/v1/notifications?page=0&size=20" -Token $PmToken
Assert-Api -Step "13.NotifInboxList" -Endpoint "GET /api/v1/notifications" -Role "PM" -Resp $notifList -Condition { param($d) $null -ne $d.items } -ConditionDesc "inbox page" | Out-Null

$notifUnread = Invoke-Api -Method "GET" -Path "/api/v1/notifications/unread-count" -Token $PmToken
Assert-Api -Step "13.NotifUnreadCount" -Endpoint "GET /api/v1/notifications/unread-count" -Role "PM" -Resp $notifUnread -Condition { param($d) $d.unreadCount -ge 0 } -ConditionDesc "unreadCount" | Out-Null

$notifReadAll = Invoke-Api -Method "POST" -Path "/api/v1/notifications/read-all" -Token $PmToken
Assert-Api -Step "13.NotifReadAll" -Endpoint "POST /api/v1/notifications/read-all" -Role "PM" -Resp $notifReadAll -Condition { param($d) $d.updated -ge 0 } -ConditionDesc "marked read" | Out-Null

# SSE stream ticket + stream connection check
$sseTicket = Invoke-Api -Method "POST" -Path "/api/v1/notifications/stream-ticket" -Token $PmToken
Assert-Api -Step "13.NotifSseTicket" -Endpoint "POST /api/v1/notifications/stream-ticket" -Role "PM" -Resp $sseTicket -Condition { param($d) [bool]$d.ticket } -ConditionDesc "ticket issued" | Out-Null

if ($sseTicket.Ok) {
    $sseReqId = "E2E-" + [Guid]::NewGuid().ToString()
    try {
        Add-Type -AssemblyName System.Net.Http
        $httpClient = New-Object System.Net.Http.HttpClient
        $httpClient.Timeout = [TimeSpan]::FromSeconds(6)
        $httpReq = New-Object System.Net.Http.HttpRequestMessage([System.Net.Http.HttpMethod]::Get, "$BaseUrl/api/v1/notifications/stream?ticket=$($sseTicket.Data.ticket)")
        $httpReq.Headers.Add("Authorization", "Bearer $PmToken")
        $httpReq.Headers.Add("X-Correlation-Id", $sseReqId)
        $httpResp = $httpClient.SendAsync($httpReq, [System.Net.Http.HttpCompletionOption]::ResponseHeadersRead).GetAwaiter().GetResult()
        $sc = [int]$httpResp.StatusCode
        $ct = if ($httpResp.Content.Headers.ContentType) { $httpResp.Content.Headers.ContentType.ToString() } else { "" }
        $httpResp.Dispose()
        $httpClient.Dispose()
        $okSse = ($sc -eq 200 -and $ct -match "text/event-stream")
        Record-Step -Step "13.NotifSseConnect" -Endpoint "GET /api/v1/notifications/stream" -Role "PM" -Expected "200 text/event-stream" -Actual "$sc $ct" -Passed $okSse -RequestId $sseReqId
    } catch {
        Record-Step -Step "13.NotifSseConnect" -Endpoint "GET /api/v1/notifications/stream" -Role "PM" -Expected "200 text/event-stream" -Actual $_.Exception.Message -Passed $false -RequestId $sseReqId
    }
}

# Notification Policy GET/PUT as ADMIN (A1 fix!)
$polGet = Invoke-Api -Method "GET" -Path "/api/v1/admin/notification-policy" -Token $AdminToken
Assert-Api -Step "13.NotifPolicyGet" -Endpoint "GET /api/v1/admin/notification-policy" -Role "ADMIN" -Resp $polGet -Condition { param($d) @($d).Count -ge 1 } -ConditionDesc "policy rules" | Out-Null
$firstRule = $polGet.Data[0]
$polPut = Invoke-Api -Method "PUT" -Path "/api/v1/admin/notification-policy" -Token $AdminToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-pol-put" } -Body @{
    eventType = $firstRule.eventType; roleCode = $firstRule.roleCode; enabled = $firstRule.enabled; priority = $firstRule.defaultPriority
}
Assert-Api -Step "13.NotifPolicyPut" -Endpoint "PUT /api/v1/admin/notification-policy" -Role "ADMIN" -Resp $polPut -ConditionDesc "policy updated" | Out-Null

# Email admin endpoints
$emailSetGet = Invoke-Api -Method "GET" -Path "/api/v1/admin/notifications/email/settings" -Token $AdminToken
Assert-Api -Step "13.EmailSettingsGet" -Endpoint "GET /api/v1/admin/notifications/email/settings" -Role "ADMIN" -Resp $emailSetGet -Condition { param($d) @($d).Count -ge 1 } -ConditionDesc "email settings" | Out-Null
$emailSetPut = Invoke-Api -Method "PUT" -Path "/api/v1/admin/notifications/email/settings/$($emailSetGet.Data[0].eventType)" -Token $AdminToken -Body @{ enabled = $emailSetGet.Data[0].enabled }
Assert-Api -Step "13.EmailSettingsPut" -Endpoint "PUT /api/v1/admin/notifications/email/settings/{type}" -Role "ADMIN" -Resp $emailSetPut -ConditionDesc "updated" | Out-Null
$emailOutbox = Invoke-Api -Method "GET" -Path "/api/v1/admin/notifications/email/outbox" -Token $AdminToken
Assert-Api -Step "13.EmailOutboxList" -Endpoint "GET /api/v1/admin/notifications/email/outbox" -Role "ADMIN" -Resp $emailOutbox -Condition { param($d) $null -ne $d.items } -ConditionDesc "outbox page" | Out-Null
$emailTest = Invoke-Api -Method "POST" -Path "/api/v1/admin/notifications/email/test" -Token $AdminToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-email-test" }
Assert-Api -Step "13.EmailTestSend" -Endpoint "POST /api/v1/admin/notifications/email/test" -Role "ADMIN" -Resp $emailTest -Condition { param($d) [bool]$d.outcome } -ConditionDesc "mail test result" | Out-Null

# ==============================================================================
# STEP 14: RECONCILIATION (run, list, dashboard-counts, acknowledge >= 10 chars)
# ==============================================================================
$recRun = Invoke-Api -Method "POST" -Path "/api/v1/reconciliation/runs" -Token $PmToken
Assert-Api -Step "14.ReconRun" -Endpoint "POST /api/v1/reconciliation/runs" -Role "PM" -Resp $recRun -Condition { param($d) [bool]$d.runId } -ConditionDesc "runId returned" | Out-Null

$recList = Invoke-Api -Method "GET" -Path "/api/v1/reconciliation/runs" -Token $PmToken
Assert-Api -Step "14.ReconList" -Endpoint "GET /api/v1/reconciliation/runs" -Role "PM" -Resp $recList -Condition { param($d) $d.items.Count -ge 1 } -ConditionDesc "runs listed" | Out-Null

$recCounts = Invoke-Api -Method "GET" -Path "/api/v1/reconciliation/dashboard-counts" -Token $PmToken
Assert-Api -Step "14.ReconCounts" -Endpoint "GET /api/v1/reconciliation/dashboard-counts" -Role "PM" -Resp $recCounts -Condition { param($d) $d.high -ge 0 } -ConditionDesc "counts returned" | Out-Null

# Check if there is a reconciliation item fingerprint in velan_dev to acknowledge (or verify short-note 400 validation)
$fpJava = Join-Path $env:TEMP "velan_e2e_recon_fp.java"
[System.IO.File]::WriteAllText($fpJava, @'
import java.sql.*;
public class velan_e2e_recon_fp {
    public static void main(String[] args) throws Exception {
        try (Connection c = DriverManager.getConnection(System.getenv("DATABASE_URL"), System.getenv("DB_USER"), System.getenv("DB_PASSWORD"))) {
            c.setSchema("velan_dev");
            try (Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT fingerprint FROM velan_dev.reconciliation_items ORDER BY id DESC LIMIT 1")) {
                if (rs.next()) System.out.println(rs.getString(1));
            }
        }
    }
}
'@, (New-Object System.Text.UTF8Encoding($false)))
$latestFp = (& java -cp $pgJar $fpJava 2>$null | Select-Object -First 1)
if ($latestFp) {
    $ackShort = Invoke-Api -Method "POST" -Path "/api/v1/reconciliation/items/$latestFp/acknowledge" -Token $PmToken -Body @{ note = "short" }
    Assert-Api -Step "14.ReconAckShortReject" -Endpoint "POST /api/v1/reconciliation/items/{fp}/acknowledge" -Role "PM" -Resp $ackShort -ExpectedStatus @(400) -ConditionDesc "400 note < 10 chars" | Out-Null
    $ackOk = Invoke-Api -Method "POST" -Path "/api/v1/reconciliation/items/$latestFp/acknowledge" -Token $PmToken -Body @{ note = "E2E verified and acknowledged mismatch item" }
    Assert-Api -Step "14.ReconAckOk" -Endpoint "POST /api/v1/reconciliation/items/{fp}/acknowledge" -Role "PM" -Resp $ackOk -Condition { param($d) $d.status -eq "ACKNOWLEDGED" } -ConditionDesc "ACKNOWLEDGED" | Out-Null
} else {
    $ackShort = Invoke-Api -Method "POST" -Path "/api/v1/reconciliation/items/nonexistent-fp/acknowledge" -Token $PmToken -Body @{ note = "short" }
    Assert-Api -Step "14.ReconAckShortReject" -Endpoint "POST /api/v1/reconciliation/items/{fp}/acknowledge" -Role "PM" -Resp $ackShort -ExpectedStatus @(400) -ConditionDesc "400 note < 10 chars" | Out-Null
}

# ==============================================================================
# STEP 15: AUDIT LOGS (A4 endpoint returns actions above)
# ==============================================================================
$auditAll = Invoke-Api -Method "GET" -Path "/api/v1/admin/audit-logs?page=0&size=20" -Token $AdminToken
Assert-Api -Step "15.AuditLogsList" -Endpoint "GET /api/v1/admin/audit-logs" -Role "ADMIN" -Resp $auditAll -Condition { param($d) $d.totalElements -gt 0 -and $d.items.Count -gt 0 } -ConditionDesc "audit items present" | Out-Null

$auditSc = Invoke-Api -Method "GET" -Path "/api/v1/admin/audit-logs?scId=$MainScId&page=0&size=50" -Token $AdminToken
Assert-Api -Step "15.AuditLogsBySc" -Endpoint "GET /api/v1/admin/audit-logs?scId=..." -Role "ADMIN" -Resp $auditSc -Condition { param($d) $d.totalElements -ge 1 } -ConditionDesc "SC audit events" | Out-Null

# ==============================================================================
# STEP 16: SECURITY MATRIX (ALL 281 catalog endpoints x 6 roles + unauthenticated)
# ==============================================================================
# Fetch effective permissions for each of the 6 role users via /auth/me
$RolePerms = @{}
foreach ($role in $Roles) {
    $meR = Invoke-Api -Method "GET" -Path "/api/v1/auth/me" -Token $Tokens[$role]
    $RolePerms[$role] = New-Object System.Collections.Generic.HashSet[string]
    foreach ($p in $meR.Data.permissions) { [void]$RolePerms[$role].Add($p) }
}

function Test-RolePermExpr {
    param([string]$Expr, [string]$Role)
    if ($Expr -eq "PUBLIC" -or $Expr -eq "AUTHENTICATED") { return $true }
    if ($Expr -eq "ROLE_ADMIN") { return ($Role -eq "ADMIN") }
    if ($Expr -eq "REPORTS_VIEW + (ROLE_ADMIN OR ROLE_MANAGEMENT)") {
        return ($RolePerms[$Role].Contains("REPORTS_VIEW") -and ($Role -in @("ADMIN", "MANAGEMENT")))
    }
    $orParts = $Expr -split "\s+OR\s+"
    foreach ($part in $orParts) {
        $p = $part.Trim()
        if ($RolePerms[$Role].Contains($p)) { return $true }
    }
    return $false
}

$Catalog = Import-Csv $CatalogCsvPath
$DummyUuid = "00000000-0000-4000-8000-000000000099"
$MatrixMismatches = 0
$MatrixChecks = 0

$MatrixQueryOverrides = @{
    "GET /api/v1/daily-priority" = "?priorityDate=$TodayIst&operatorId=$DummyUuid"
    "GET /api/v1/daily-priority/candidates" = "?priorityDate=$TodayIst&operatorId=$DummyUuid"
    "GET /api/v1/worklists/board" = "?date=$TodayIst"
    "GET /api/v1/worklists/board/pieces" = "?date=$TodayIst"
    "GET /api/v1/worklists/operator" = "?date=$TodayIst"
    "GET /api/v1/worklists/qc" = "?date=$TodayIst"
    "GET /api/v1/worklists/qc/summary" = "?date=$TodayIst"
    "GET /api/v1/piece-operations/grid" = "?entryId=$DummyUuid"
    "GET /api/v1/qc/piece-operations/grid" = "?scProductId=$DummyUuid&snapshotStepId=$DummyUuid"
    "GET /api/v1/dashboard/drilldown/pieces" = "?scId=$MainScId&productId=$($ProdFlange.id)"
    "GET /api/v1/notifications/stream" = "?ticket=invalid"
    "DELETE /api/v1/process-templates/{id}/steps/{stepId}" = "?version=0"
    "DELETE /api/v1/size-cards/{scId}/products/{scProductId}" = "?version=0"
    "DELETE /api/v1/users/{id}/access/permissions/{permission}" = "?reason=E2E"
    "POST /api/v1/dynamic-values/import/preview" = "?scId=$DummyUuid"
}
$MatrixBodyOverrides = @{
    "DELETE /api/v1/drawings/{drawingId}" = @{ reason = "E2E security check" }
    "DELETE /api/v1/operations/{operationId}/machines/{machineId}" = @{ reason = "E2E security check" }
    "PATCH /api/v1/checklists/{id}/status" = @{ active = $false; reason = "E2E security check" }
    "PATCH /api/v1/departments/{id}/status" = @{ active = $false; reason = "E2E security check" }
    "PATCH /api/v1/machines/{id}/status" = @{ active = $false; reason = "E2E security check" }
    "PATCH /api/v1/operations/{id}/status" = @{ active = $false; reason = "E2E security check" }
    "PATCH /api/v1/parameters/{id}/status" = @{ active = $false; reason = "E2E security check" }
    "PATCH /api/v1/parameters/{parameterId}/options/{optionId}/status" = @{ active = $false; reason = "E2E security check" }
    "POST /api/v1/admin/integrations/ecr/outbox/{id}/retry" = @{ ambiguousConfirmed = $false; reason = "E2E security check" }
    "POST /api/v1/admin/storage/cleanup/dead-letters/{id}/retry" = @{ reason = "E2E security check" }
    "POST /api/v1/checklists" = @{ code = "E2E-MX-CL"; name = "Matrix CL" }
    "POST /api/v1/checklists/{checklistId}/parameters" = @{ parameterId = $DummyUuid }
    "POST /api/v1/daily-priority/copy" = @{ sourceDate = $TodayIst; targetDate = $TodayIst; sourceOperatorId = $DummyUuid; targetOperatorId = $DummyUuid }
    "POST /api/v1/daily-priority/entries" = @{ scProductId = $DummyUuid; snapshotStepId = $DummyUuid; operatorId = $DummyUuid; priorityDate = $TodayIst; priorityRank = 1 }
    "POST /api/v1/daily-priority/entries/{entryId}/reassign" = @{ newOperatorId = $DummyUuid; reason = "E2E security check"; version = 0 }
    "POST /api/v1/daily-priority/entries/{entryId}/remove" = @{ reason = "E2E security check"; version = 0 }
    "POST /api/v1/daily-priority/reassign-from-inactive" = @{ fromOperatorId = $DummyUuid; toOperatorId = $DummyUuid; fromDate = $TodayIst; toDate = $TodayIst; reason = "E2E security check" }
    "POST /api/v1/departments" = @{ code = "E2E-MX-DEPT"; name = "Matrix Dept" }
    "POST /api/v1/machines" = @{ code = "E2E-MX-MC"; name = "Matrix Machine"; sectionId = $DummyUuid }
    "POST /api/v1/operations" = @{ code = "E2E-MX-OP"; name = "Matrix Op"; sectionId = $DummyUuid; kind = "IN_HOUSE" }
    "POST /api/v1/operations/{operationId}/checklists" = @{ checklistId = $DummyUuid }
    "POST /api/v1/operations/{operationId}/machines" = @{ machineId = $DummyUuid }
    "POST /api/v1/operations/{operationId}/parameters" = @{ parameterId = $DummyUuid }
    "POST /api/v1/parameters" = @{ code = "E2E-MX-P"; name = "Matrix Param"; kind = "DYNAMIC"; dataType = "NUMERIC"; unit = "mm"; isOptional = $false }
    "POST /api/v1/parameters/{parameterId}/options" = @{ code = "E2E-MX-O"; label = "Opt" }
    "PUT /api/v1/admin/notification-policy" = @{ eventType = "SC_DELIVERED"; roleCode = "PM"; enabled = $true; priority = "NORMAL" }
    "PUT /api/v1/admin/notifications/email/settings/{eventType}" = @{ enabled = $true }
    "PUT /api/v1/admin/users/{userId}/notification-overrides" = @{ eventType = "SC_DELIVERED"; enabled = $true }
    "PUT /api/v1/checklists/{checklistId}/parameters/reorder" = @{ parameterIds = @($DummyUuid) }
    "PUT /api/v1/checklists/{id}" = @{ name = "Matrix CL" }
    "PUT /api/v1/daily-priority/reorder" = @{ operatorId = $DummyUuid; priorityDate = $TodayIst; items = @(@{ entryId = $DummyUuid; priorityRank = 1 }) }
    "PUT /api/v1/departments/{id}" = @{ code = "E2E-MX-D"; name = "Matrix Dept" }
    "PUT /api/v1/machines/{id}" = @{ name = "Matrix Machine"; sectionId = $DummyUuid }
    "PUT /api/v1/operations/{id}" = @{ name = "Matrix Op"; sectionId = $DummyUuid; kind = "IN_HOUSE" }
    "PUT /api/v1/operations/{operationId}/checklists/reorder" = @{ checklistIds = @($DummyUuid) }
    "PUT /api/v1/operations/{operationId}/parameters/reorder" = @{ parameterIds = @($DummyUuid) }
    "PUT /api/v1/parameters/{id}" = @{ name = "Matrix Param"; kind = "DYNAMIC"; dataType = "NUMERIC"; unit = "mm"; isOptional = $false }
    "PUT /api/v1/parameters/{parameterId}/options/{optionId}" = @{ label = "Opt" }
    "PUT /api/v1/parameters/{parameterId}/options/reorder" = @{ optionIds = @($DummyUuid) }
    "POST /api/v1/dynamic-values/import/commit" = @{ importBatchId = $DummyUuid }
    "DELETE /api/v1/process-templates/{id}/steps/{stepId}" = @{ version = 0 }
    "DELETE /api/v1/size-cards/{scId}/products/{scProductId}" = @{ version = 0; reason = "E2E" }
    "DELETE /api/v1/users/{id}/access/permissions/{permission}" = @{ reason = "E2E security check" }
    "PATCH /api/v1/products/{productId}/extension" = @{ isExtension = $true }
    "PATCH /api/v1/sections/{id}/status" = @{ active = $false; reason = "E2E" }
    "PATCH /api/v1/units/{id}/status" = @{ active = $false; reason = "E2E" }
    "PATCH /api/v1/users/{id}/status" = @{ active = $false; reason = "E2E" }
    "PATCH /api/v1/vendors/{id}/status" = @{ active = $false; reason = "E2E" }
    "POST /api/v1/piece-operations/grid/apply-to-all" = @{ entryId = $DummyUuid; sourcePieceOperationId = $DummyUuid; targets = @(@{ pieceOperationId = $DummyUuid; version = 0 }); overwrite = $true }
    "POST /api/v1/piece-operations/open" = @{ entryId = $DummyUuid; pieceOperationIds = @($DummyUuid) }
    "POST /api/v1/piece-operations/review" = @{ entryId = $DummyUuid; pieceOperationIds = @($DummyUuid) }
    "POST /api/v1/piece-operations/submit" = @{ entryId = $DummyUuid; pieceOperations = @(@{ pieceOperationId = $DummyUuid; version = 0 }) }
    "POST /api/v1/process-templates" = @{ code = "E2E-MX-T"; name = "Matrix Tpl"; operationIds = @($DummyUuid) }
    "POST /api/v1/process-templates/{id}/activate" = @{ version = 0 }
    "POST /api/v1/process-templates/{id}/apply" = @{ version = 0; name = "Matrix"; operationIds = @($DummyUuid); applyToExisting = $false; previewToken = "x" }
    "POST /api/v1/process-templates/{id}/apply-preview" = @{ version = 0; operationIds = @($DummyUuid) }
    "POST /api/v1/process-templates/{id}/clone" = @{ code = "E2E-MX-TC"; name = "Matrix Tpl Clone" }
    "POST /api/v1/process-templates/{id}/deactivate" = @{ version = 0; reason = "E2E" }
    "POST /api/v1/process-templates/{id}/reactivate" = @{ version = 0 }
    "POST /api/v1/process-templates/{id}/steps" = @{ operationId = $DummyUuid; version = 0 }
    "POST /api/v1/purchase-orders" = @{ poNumber = "E2E-MX-PO" }
    "POST /api/v1/purchase-orders/{id}/cancel" = @{ reason = "E2E cancel check"; version = 0 }
    "POST /api/v1/qc/exceptions/{exceptionId}/disposition" = @{ disposition = "EXTRA_PROCESS"; reason = "E2E"; expectedVersion = 0 }
    "POST /api/v1/qc/exceptions/{exceptionId}/execute" = @{ executionType = "RETURN"; targetSnapshotStepId = $DummyUuid; expectedVersion = 0 }
    "POST /api/v1/qc/exceptions/execute" = @{ exceptions = @(@{ exceptionId = $DummyUuid; expectedVersion = 0 }); executionType = "RETURN"; targetSnapshotStepId = $DummyUuid }
    "POST /api/v1/qc/piece-operations/grid/apply-to-all" = @{ scProductId = $DummyUuid; snapshotStepId = $DummyUuid; sourcePieceOperationId = $DummyUuid; targets = @(@{ pieceOperationId = $DummyUuid; version = 0 }); overwrite = $true }
    "POST /api/v1/qc/piece-operations/open" = @{ scProductId = $DummyUuid; snapshotStepId = $DummyUuid; pieceOperationIds = @($DummyUuid) }
    "POST /api/v1/qc/piece-operations/release" = @{ scProductId = $DummyUuid; snapshotStepId = $DummyUuid; pieceOperationIds = @($DummyUuid); reason = "E2E" }
    "POST /api/v1/qc/piece-operations/review" = @{ scProductId = $DummyUuid; snapshotStepId = $DummyUuid; pieceOperationIds = @($DummyUuid) }
    "POST /api/v1/qc/piece-operations/submit" = @{ scProductId = $DummyUuid; snapshotStepId = $DummyUuid; pieceOperations = @(@{ pieceOperationId = $DummyUuid; version = 0 }) }
    "POST /api/v1/reconciliation/items/{fingerprint}/acknowledge" = @{ note = "E2E acknowledge note >= 10 chars" }
    "POST /api/v1/rm-intake/attention/{id}/dismiss" = @{ note = "E2E" }
    "POST /api/v1/rm-intake/attention/{id}/resolve" = @{ note = "E2E" }
    "POST /api/v1/sections" = @{ code = "E2E-MX-S"; name = "Matrix Sec" }
    "POST /api/v1/size-cards" = @{ scNumber = "E2E-MX-SC"; poId = $DummyUuid; confirmCreateNew = $true; products = @(@{ productName = "P"; quantity = 1; set = $false }) }
    "POST /api/v1/size-cards/{scId}/cancel" = @{ version = 0; reason = "E2E cancel check" }
    "POST /api/v1/size-cards/{scId}/products" = @{ productName = "P"; quantity = 1; set = $false }
    "POST /api/v1/size-cards/{scId}/products/{scProductId}/convert-to-set" = @{ version = 0 }
    "POST /api/v1/size-cards/{scId}/products/{scProductId}/material-issued" = @{ reason = "E2E" }
    "POST /api/v1/size-cards/{scId}/products/{scProductId}/material-issued/revoke" = @{ reason = "E2E" }
    "POST /api/v1/size-cards/{scId}/rm-revisions/{revisionId}/acknowledge" = @{ note = "E2E" }
    "POST /api/v1/size-cards/{scId}/rm-revisions/{revisionId}/dismiss" = @{ note = "E2E" }
    "POST /api/v1/size-cards/{scId}/start" = @{ version = 0 }
    "POST /api/v1/units" = @{ code = "E2E-MX-U"; name = "Matrix Unit" }
    "POST /api/v1/users" = @{ name = "M"; employeeId = "E2E-MX-E"; departmentId = $DummyUuid; login = "e2emxuser"; role = "OPERATOR"; sectionIds = @($DummyUuid) }
    "POST /api/v1/vendor-dcs/attention/{attentionId}/split-set" = @{ hmQty = 1; lmQty = 1 }
    "POST /api/v1/vendors" = @{ code = "E2E-MX-V"; name = "Matrix Vendor" }
    "PUT /api/v1/piece-operations/grid" = @{ entryId = $DummyUuid; rows = @(@{ pieceOperationId = $DummyUuid; version = 0; cells = @(@{ stepParameterId = $DummyUuid; value = 1.0 }) }) }
    "PUT /api/v1/process-templates/{id}" = @{ name = "Matrix Tpl"; version = 0 }
    "PUT /api/v1/process-templates/{id}/steps" = @{ operationIds = @($DummyUuid); version = 0 }
    "PUT /api/v1/process-templates/{id}/steps/{stepId}" = @{ operationId = $DummyUuid; version = 0 }
    "PUT /api/v1/process-templates/{id}/steps/reorder" = @{ stepIds = @($DummyUuid); version = 0 }
    "PUT /api/v1/qc/piece-operations/grid" = @{ scProductId = $DummyUuid; snapshotStepId = $DummyUuid; rows = @(@{ pieceOperationId = $DummyUuid; version = 0; cells = @(@{ stepParameterId = $DummyUuid; value = 1.0 }) }) }
    "PUT /api/v1/sections/{id}" = @{ code = "E2E-MX-S"; name = "Matrix Sec" }
    "PUT /api/v1/size-cards/{scId}/products/{scProductId}" = @{ productName = "P"; quantity = 1; version = 0 }
    "PUT /api/v1/size-cards/{scId}/products/{scProductId}/template" = @{ templateId = $DummyUuid; version = 0; confirmOverwriteDynamicValues = $false }
    "PUT /api/v1/units/{id}" = @{ name = "Matrix Unit" }
    "PUT /api/v1/users/{id}" = @{ name = "M"; employeeId = "E2E-MX-E"; departmentId = $DummyUuid }
    "PUT /api/v1/users/{id}/access/modules/{module}" = @{ state = "ALLOW"; reason = "E2E" }
    "PUT /api/v1/users/{id}/access/permissions/{permission}" = @{ effect = "ALLOW"; reason = "E2E" }
    "PUT /api/v1/users/{id}/role" = @{ role = "OPERATOR"; reason = "E2E" }
    "PUT /api/v1/users/{id}/sections" = @{ sectionIds = @($DummyUuid); reason = "E2E" }
    "PUT /api/v1/vendors/{id}" = @{ name = "Matrix Vendor" }
}

foreach ($row in $Catalog) {
    $m = $row.method
    $rawPath = $row.path
    $perm = $row.required_permission
    $isC1 = ($row.notes -match "manual-fulfilment-enabled")

    # Resolve path variables cleanly
    $testPath = $rawPath `
        -replace "\{scId\}", $DummyUuid `
        -replace "\{id\}", $DummyUuid `
        -replace "\{userId\}", $DummyUuid `
        -replace "\{scProductId\}", $DummyUuid `
        -replace "\{productId\}", $DummyUuid `
        -replace "\{drawingId\}", $DummyUuid `
        -replace "\{pieceId\}", $DummyUuid `
        -replace "\{pieceOperationId\}", $DummyUuid `
        -replace "\{stepParameterId\}", $DummyUuid `
        -replace "\{exceptionId\}", $DummyUuid `
        -replace "\{dcId\}", $DummyUuid `
        -replace "\{attentionId\}", $DummyUuid `
        -replace "\{revisionId\}", $DummyUuid `
        -replace "\{entryId\}", $DummyUuid `
        -replace "\{operationId\}", $DummyUuid `
        -replace "\{checklistId\}", $DummyUuid `
        -replace "\{parameterId\}", $DummyUuid `
        -replace "\{optionId\}", $DummyUuid `
        -replace "\{stepId\}", $DummyUuid `
        -replace "\{reportId\}", $DummyUuid `
        -replace "\{templateId\}", $DummyUuid `
        -replace "\{packingId\}", $DummyUuid `
        -replace "\{dispatchId\}", $DummyUuid `
        -replace "\{deliveryId\}", $DummyUuid `
        -replace "\{importBatchId\}", $DummyUuid `
        -replace "\{machineId\}", $DummyUuid `
        -replace "\{module\}", "SIZE_CARDS" `
        -replace "\{permission\}", "SC_STATUS_VIEW" `
        -replace "\{eventType\}", "SC_DELIVERED" `
        -replace "\{reportDate\}", $TodayIst `
        -replace "\{rmScId\}", "e2e-dummy-rm" `
        -replace "\{fingerprint\}", ("0" * 64)

    $epKey = "$m $rawPath"
    if ($MatrixQueryOverrides.ContainsKey($epKey)) {
        $qStr = $MatrixQueryOverrides[$epKey]
        $testPath = "$testPath$qStr"
    }

    # Skip mutating logout/refresh/change-password with valid tokens or avoid destroying active session tokens!
    $bodyObj = if ($m -in @("POST", "PUT", "PATCH", "DELETE")) {
        if ($MatrixBodyOverrides.ContainsKey($epKey)) { $MatrixBodyOverrides[$epKey] } else { @{} }
    } else { $null }
    if ($testPath -eq "/api/v1/auth/logout" -or $testPath -eq "/api/v1/auth/refresh" -or $testPath -eq "/api/v1/auth/change-password") {
        $bodyObj = @{ refreshToken = "invalid"; currentPassword = "x"; newPassword = "y" }
    }
    if ($testPath -eq "/api/v1/auth/login") {
        $bodyObj = @{ login = "nonexistent-e2e-user"; password = "BadPassword1" }
    }

    # 1. C-1 disabled endpoints: assert 404 for ADMIN and 401 for ANON
    if ($isC1) {
        $rAnon = Invoke-Api -Method $m -Path $testPath -Body $bodyObj
        $MatrixChecks++
        if ($rAnon.Status -ne 401) {
            $MatrixMismatches++
            Record-Step -Step "16.Matrix.C1" -Endpoint "$m $rawPath" -Role "ANON" -Expected "401" -Actual "$($rAnon.Status)" -Passed $false -RequestId $rAnon.RequestId
        }
        $rAdmin = Invoke-Api -Method $m -Path $testPath -Token $AdminToken -Body $bodyObj
        $MatrixChecks++
        if ($rAdmin.Status -ne 404 -and $rAdmin.Status -ne 403) {
            $MatrixMismatches++
            Record-Step -Step "16.Matrix.C1" -Endpoint "$m $rawPath" -Role "ADMIN" -Expected "404/403" -Actual "$($rAdmin.Status)" -Passed $false -RequestId $rAdmin.RequestId
        }
        continue
    }

    # 2. Unauthenticated check (except PUBLIC & SSE /stream which uses ticket? Note /stream requires auth too!)
    if ($perm -ne "PUBLIC") {
        $rAnon = Invoke-Api -Method $m -Path $testPath -Body $bodyObj
        $MatrixChecks++
        if ($rAnon.Status -ne 401) {
            $MatrixMismatches++
            Record-Step -Step "16.Matrix.Anon" -Endpoint "$m $rawPath" -Role "ANON" -Expected "401" -Actual "$($rAnon.Status)" -Passed $false -RequestId $rAnon.RequestId
        }
    }

    # 3. Check all 6 roles
    foreach ($role in $Roles) {
        $roleTestPath = $testPath
        if ($epKey -eq "GET /api/v1/daily-priority") {
            $roleTestPath = $rawPath + "?priorityDate=$TodayIst&operatorId=$($Users[$role].id)"
        }
        $reqBytes = $null
        $reqCt = "application/json"
        $useBody = $bodyObj
        if ($row.request_dto_fields -match "MultipartFile" -or ($m -eq "POST" -and ($rawPath -match "/drawings(/\{drawingId\}/replace)?$" -or $rawPath -match "/file$"))) {
            $mpDummy = New-MultipartBody -FieldName "file" -FileName "dummy.txt" -FileContentType "text/plain" -FileBytes ([byte[]](65,66))
            $reqBytes = $mpDummy.Bytes
            $reqCt = "multipart/form-data; boundary=$($mpDummy.Boundary)"
            $useBody = $null
        }
        $extraH = @{}
        if ($row.request_dto_fields -match "Idempotency-Key") {
            $extraH["Idempotency-Key"] = "$Pfx-mx-$role-" + [Guid]::NewGuid().ToString("N").Substring(0,8)
        }

        $rRole = Invoke-Api -Method $m -Path $roleTestPath -Token $Tokens[$role] -Body $useBody -RawBytes $reqBytes -RawContentType $reqCt -ExtraHeaders $extraH
        $MatrixChecks++
        $shouldAllow = Test-RolePermExpr -Expr $perm -Role $role
        if ($rawPath -eq "/api/v1/dashboard/shop-floor") {
            $shouldAllow = $shouldAllow -and ($RoleDashSections[$role].Contains("SHOP_FLOOR") -or $RoleDashSections[$role].Contains("OPERATOR_WORK"))
        } elseif ($rawPath -eq "/api/v1/dashboard/vendor") {
            $shouldAllow = $shouldAllow -and $RoleDashSections[$role].Contains("VENDOR")
        } elseif ($rawPath -eq "/api/v1/dashboard/quality") {
            $shouldAllow = $shouldAllow -and $RoleDashSections[$role].Contains("QUALITY")
        } elseif ($rawPath -eq "/api/v1/dashboard/sc-progress") {
            $shouldAllow = $shouldAllow -and $RoleDashSections[$role].Contains("SC_PROGRESS")
        } elseif ($rawPath -eq "/api/v1/worklists/board" -or $rawPath -eq "/api/v1/worklists/board/pieces") {
            $shouldAllow = $RolePerms[$role].Contains("PLANNING_MANAGE") -or ($RolePerms[$role].Contains("PLANNING_VIEW") -and $role -ne "OPERATOR")
        }

        if ($shouldAllow) {
            $ok = if ($perm -eq "PUBLIC") { ($rRole.Status -ne 403) } else { ($rRole.Status -ne 401 -and $rRole.Status -ne 403) }
            if (-not $ok) {
                $MatrixMismatches++
                Record-Step -Step "16.Matrix" -Endpoint "$m $rawPath" -Role $role -Expected "ALLOWED (!403)" -Actual "$($rRole.Status)" -Passed $false -RequestId $rRole.RequestId
            }
        } else {
            # Denied role: expect 403 (or 400 when Spring MVC @Valid rejects empty {} before AOP @PreAuthorize)
            $ok = ($rRole.Status -eq 403)
            if (-not $ok) {
                $MatrixMismatches++
                Record-Step -Step "16.Matrix" -Endpoint "$m $rawPath" -Role $role -Expected "403" -Actual "$($rRole.Status)" -Passed $false -RequestId $rRole.RequestId
            }
        }
    }
}
Record-Step -Step "16.SecurityMatrixSummary" -Endpoint "ALL $($Catalog.Count) endpoints x 6 roles + ANON" -Role "ALL" -Expected "0 mismatches" -Actual "$MatrixMismatches mismatches across $MatrixChecks checks" -Passed ($MatrixMismatches -eq 0) -RequestId "MATRIX"

# ==============================================================================
# STEP 17: NEGATIVE & STATE-MACHINE CASES
# ==============================================================================
# 17a. Invalid transition: start already-ACTIVE MainSc -> 409/422
$scMainLatest = (Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$MainScId" -Token $PmToken).Data
$reStart = Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$MainScId/start" -Token $PmToken -Body @{ version = $scMainLatest.version }
Assert-Api -Step "17.Neg.RestartActiveSc" -Endpoint "POST /api/v1/size-cards/{scId}/start" -Role "PM" -Resp $reStart -ExpectedStatus @(409, 422) -ConditionDesc "invalid transition" | Out-Null

# 17b. Over-quantity: SC product qty > 150 -> 400/422
$overQtySc = Invoke-Api -Method "POST" -Path "/api/v1/size-cards" -Token $PmToken -Body @{
    scNumber = "$Pfx-SC-OVERQ"; poId = $PoId; confirmCreateNew = $true
    products = @(@{ productName = "$Pfx-PROD-OVERQ"; quantity = 151; set = $false })
}
Assert-Api -Step "17.Neg.OverQty151" -Endpoint "POST /api/v1/size-cards" -Role "PM" -Resp $overQtySc -ExpectedStatus @(400, 422) -ConditionDesc "qty > 150 rejected" | Out-Null

# 17c. Missing required fields -> 400 ERR_VALIDATION
$badPo = Invoke-Api -Method "POST" -Path "/api/v1/purchase-orders" -Token $PmToken -Body @{ poNumber = "" }
Assert-Api -Step "17.Neg.MissingField" -Endpoint "POST /api/v1/purchase-orders" -Role "PM" -Resp $badPo -ExpectedStatus @(400) -Condition { param($d) $d.code -eq "ERR_VALIDATION" } -ConditionDesc "ERR_VALIDATION" | Out-Null

# 17d. Duplicate submit with different payload on same Idempotency-Key -> 409
$dupKey = "$Pfx-dup-idemp"
$dispDup1 = Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$MainScId/products/$($ProdFlange.id)/material-issued" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = $dupKey } -Body @{ reason = "E2E idempotency first payload test" }
$dispDup2 = Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$MainScId/products/$($ProdFlange.id)/material-issued" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = $dupKey } -Body @{ reason = "E2E idempotency DIFFERENT payload test" }
Assert-Api -Step "17.Neg.IdempotencyMismatch" -Endpoint "POST /api/v1/size-cards/{scId}/products/{id}/material-issued" -Role "PM" -Resp $dispDup2 -ExpectedStatus @(409) -ConditionDesc "409 idempotency mismatch" | Out-Null

# 17e. Wrong section access: OPERATOR scoped to SecA tries to query PM/other operator worklist -> 403
$wrongSecWl = Invoke-Api -Method "GET" -Path "/api/v1/worklists/operator?date=$TodayIst&operatorId=$($Users['PM'].id)" -Token $OpToken
Assert-Api -Step "17.Neg.WrongOperatorWorklist" -Endpoint "GET /api/v1/worklists/operator?operatorId=other" -Role "OPERATOR" -Resp $wrongSecWl -ExpectedStatus @(403) -ConditionDesc "403 other operator" | Out-Null

# 17f. Wrong section QC worklist: QC scoped to SecA creates SC in SecB -> QC sees 0 items for SecB SC
$secBSc = (Invoke-Api -Method "POST" -Path "/api/v1/size-cards" -Token $PmToken -Body @{
    scNumber = "$Pfx-SC-SECB"; poId = $PoId; confirmCreateNew = $true
    products = @(@{ productName = "$Pfx-PROD-SECB"; quantity = 1; set = $false })
}).Data
$secBTpl = (Invoke-Api -Method "POST" -Path "/api/v1/process-templates" -Token $PmToken -Body @{
    code = "$Pfx-TPL-SB"; name = "$Pfx Sec B Flow"; operationIds = @($Ops["OPSECB"].id)
}).Data
Invoke-Api -Method "POST" -Path "/api/v1/process-templates/$($secBTpl.id)/activate" -Token $PmToken -Body @{ version = $secBTpl.version } | Out-Null
Invoke-Api -Method "PUT" -Path "/api/v1/size-cards/$($secBSc.id)/products/$($secBSc.products[0].id)/template" -Token $DesToken -Body @{ templateId = $secBTpl.id; version = $secBSc.products[0].version; confirmOverwriteDynamicValues = $false } | Out-Null
$secBScFresh = (Invoke-Api -Method "GET" -Path "/api/v1/size-cards/$($secBSc.id)" -Token $PmToken).Data
Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$($secBSc.id)/start" -Token $PmToken -Body @{ version = $secBScFresh.version } | Out-Null
Invoke-Api -Method "POST" -Path "/api/v1/size-cards/$($secBSc.id)/products/$($secBSc.products[0].id)/material-issued" -Token $PmToken -ExtraHeaders @{ "Idempotency-Key" = "$Pfx-mat-sb" } -Body @{ reason = "E2E section B material issued" } | Out-Null
$qcSecBWl = Invoke-Api -Method "GET" -Path "/api/v1/worklists/qc?scId=$($secBSc.id)" -Token $QcToken
Assert-Api -Step "17.Neg.WrongSectionQcScope" -Endpoint "GET /api/v1/worklists/qc?scId=secB" -Role "QC" -Resp $qcSecBWl -Condition { param($d) $d.items.Count -eq 0 } -ConditionDesc "0 items (SecA only)" | Out-Null

# --- Write E2E Result Markdown ---
$bt = [char]96
$md = New-Object System.Text.StringBuilder
[void]$md.AppendLine("# Velan Production - End-to-End Verification Result (2026-12-15)")
[void]$md.AppendLine("")
[void]$md.AppendLine(("- **Run ID:** {0}{1}{0}" -f $bt, $Pfx))
[void]$md.AppendLine(("- **Target:** {0}{1}{0} ({0}local-db{0}, schema {0}velan_dev{0})" -f $bt, $BaseUrl))
[void]$md.AppendLine(("- **Summary:** **{0} PASS**, **{1} FAIL** (Security matrix checks: {2}{3}{2}, mismatches: {2}{4}{2})" -f $script:PassCount, $script:FailCount, $bt, $MatrixChecks, $MatrixMismatches))
[void]$md.AppendLine("")
[void]$md.AppendLine("| Step | Endpoint | Role | Expected | Actual | Verdict | Request ID |")
[void]$md.AppendLine("|---|---|---|---|---|---|---|")
foreach ($r in $script:Results) {
    $aClean = ($r.Actual -replace "\|", "/" -replace "\r|\n", " ")
    $eClean = ($r.Expected -replace "\|", "/" -replace "\r|\n", " ")
    [void]$md.AppendLine(("| {0} | {1}{2}{1} | {3} | {4} | {5} | **{6}** | {1}{7}{1} |" -f $r.Step, $bt, $r.Endpoint, $r.Role, $eClean, $aClean, $r.Verdict, $r.RequestId))
}
$resDir = Split-Path $ResultMarkdownPath -Parent
if ($resDir) { New-Item -ItemType Directory -Force -Path $resDir | Out-Null }
[System.IO.File]::WriteAllText($ResultMarkdownPath, $md.ToString(), [System.Text.Encoding]::UTF8)

# --- Cleanup ---
if (-not $SkipCleanup) {
    Write-Host "Running guarded E2E cleanup on velan_dev..." -ForegroundColor Cyan
    & powershell -ExecutionPolicy Bypass -File "scripts/e2e/cleanup.ps1" -EnvFile $EnvFile
}

Write-Host "=== E2E DONE: PASS=$($script:PassCount) FAIL=$($script:FailCount) ===" -ForegroundColor $(if ($script:FailCount -eq 0) { "Green" } else { "Yellow" })
if ($script:FailCount -gt 0) {
    exit 1
}
