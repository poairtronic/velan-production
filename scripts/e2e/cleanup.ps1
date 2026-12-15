<#
.SYNOPSIS
Runs scripts/e2e/cleanup.sql against the Neon dev branch (schema velan_dev only).
#>
[CmdletBinding()]
param(
    [string]$EnvFile = ".env"
)

$ErrorActionPreference = "Stop"

if (Test-Path $EnvFile) {
    Get-Content $EnvFile | ForEach-Object {
        if ($_ -match '^\s*([A-Za-z0-9_]+)=(.*)$') {
            [Environment]::SetEnvironmentVariable($matches[1], $matches[2], 'Process')
        }
    }
}

if ($env:DB_SCHEMA -ne 'velan_dev') {
    throw "ABORT: DB_SCHEMA must be 'velan_dev' (found '$($env:DB_SCHEMA)')."
}
if (-not $env:DATABASE_URL -or $env:DATABASE_URL -notmatch 'currentSchema=velan_dev') {
    throw "ABORT: DATABASE_URL must include currentSchema=velan_dev."
}

$pgJar = Get-ChildItem "$env:USERPROFILE\.m2\repository\org\postgresql\postgresql" -Recurse -Filter "postgresql-*.jar" |
    Where-Object { $_.Name -notmatch 'sources|javadoc' } |
    Select-Object -First 1 -ExpandProperty FullName
if (-not $pgJar) {
    throw "PostgreSQL JDBC jar not found in $env:USERPROFILE\.m2\repository"
}

$javaHelper = Join-Path $env:TEMP "velan_e2e_sql_runner.java"
[System.IO.File]::WriteAllText($javaHelper, @'
import java.nio.file.*;
import java.sql.*;
public class velan_e2e_sql_runner {
    public static void main(String[] args) throws Exception {
        String url = System.getenv("DATABASE_URL");
        String user = System.getenv("DB_USER");
        String pass = System.getenv("DB_PASSWORD");
        String sql = Files.readString(Path.of(args[0]));
        try (Connection c = DriverManager.getConnection(url, user, pass)) {
            c.setSchema("velan_dev");
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery("SELECT current_schema()")) {
                rs.next();
                String schema = rs.getString(1);
                if (!"velan_dev".equals(schema)) {
                    throw new IllegalStateException("ABORT: current_schema is " + schema + ", expected velan_dev");
                }
            }
            try (Statement s = c.createStatement()) {
                s.execute(sql);
            }
        }
        System.out.println("Cleanup completed on velan_dev.");
    }
}
'@, (New-Object System.Text.UTF8Encoding($false)))

& java -cp $pgJar $javaHelper (Resolve-Path "scripts/e2e/cleanup.sql").Path
if ($LASTEXITCODE -ne 0) {
    throw "Cleanup failed with exit code $LASTEXITCODE"
}
