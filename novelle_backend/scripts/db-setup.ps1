# Creates NovelleDB on the SQL Server in novelle\.env (the `sqlserver` service of docker-compose.yml):
#   1. database\bootstrap\00, 01   as DB_ADMIN_USER (sa): database, the three logins and their users
#   2. database\schema\01 ... 07   as novelle_migrator: tables, indexes, full-text, views, procedures,
#                                  triggers, reference data
# Every script is idempotent, so running this again only fills in what is missing (and re-creates views,
# procedures and triggers, which use CREATE OR ALTER). Mock data: .\scripts\db-seed.ps1 afterwards.
#
#   .\scripts\db-setup.ps1
#
# Needs in novelle\.env: DB_HOST, DB_PORT, DB_ADMIN_USER, DB_ADMIN_PASSWORD, MIGRATOR_PASSWORD, APP_PASSWORD,
# RO_PASSWORD.
$ErrorActionPreference = "Stop"
Set-Location (Join-Path $PSScriptRoot "..")

$envFile = Join-Path (Join-Path $PSScriptRoot "..\..") ".env"
if (-not (Test-Path $envFile)) { throw "novelle\.env not found (copy novelle\.env.example to novelle\.env)" }
$envVars = @{}
Get-Content $envFile -Encoding UTF8 | ForEach-Object {
    if ($_ -match '^\s*([A-Za-z_][A-Za-z0-9_]*)\s*=(.*)$') {
        $value = $Matches[2].Trim()
        if ($value.Length -ge 2 -and $value[0] -eq $value[-1] -and "'`"".Contains($value[0])) {
            $value = $value.Substring(1, $value.Length - 2)      # quoted value
        }
        $envVars[$Matches[1]] = $value
    }
}
foreach ($k in "DB_HOST", "DB_ADMIN_USER", "DB_ADMIN_PASSWORD", "MIGRATOR_PASSWORD", "APP_PASSWORD", "RO_PASSWORD") {
    if (-not $envVars[$k]) { throw "$k missing in novelle\.env" }
}
$port = if ($envVars["DB_PORT"]) { $envVars["DB_PORT"] } else { "1433" }
# sqlcmd (ODBC Driver 17 on Windows) cannot connect to the container by the name "localhost".
$dbHost = if ($envVars["DB_HOST"] -eq "localhost") { "127.0.0.1" } else { $envVars["DB_HOST"] }
$server = "$dbHost,$port"

function Invoke-Sql([string]$User, [string]$Password, [string]$Database, [string]$File, [string[]]$Extra = @()) {
    Write-Host "=== $File ($User) ==="
    $env:SQLCMDPASSWORD = $Password
    & sqlcmd -S $server -U $User -d $Database -C -b -l 30 -f 65001 -W -s "|" @Extra -i $File
    $code = $LASTEXITCODE
    Remove-Item Env:SQLCMDPASSWORD
    if ($code -ne 0) { throw "sqlcmd failed on $File (exit code $code)" }
}

$admin = $envVars["DB_ADMIN_USER"]; $adminPassword = $envVars["DB_ADMIN_PASSWORD"]
Invoke-Sql $admin $adminPassword "master" "database\bootstrap\00_create_database.sql"
Invoke-Sql $admin $adminPassword "master" "database\bootstrap\01_create_logins_users.sql" @(
    "-v", "MIGRATOR_PASSWORD=$($envVars['MIGRATOR_PASSWORD'])",
    "-v", "APP_PASSWORD=$($envVars['APP_PASSWORD'])",
    "-v", "RO_PASSWORD=$($envVars['RO_PASSWORD'])")

foreach ($f in Get-ChildItem "database\schema\*.sql" | Sort-Object Name) {
    Invoke-Sql "novelle_migrator" $envVars["MIGRATOR_PASSWORD"] "NovelleDB" "database\schema\$($f.Name)"
}
Write-Host "Database ready. Next: .\scripts\db-seed.ps1 (mock data)."
