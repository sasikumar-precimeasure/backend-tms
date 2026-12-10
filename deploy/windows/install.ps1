<#
.SYNOPSIS
  One-time setup of TMS Backend on Windows Server 2022 (plain jar, HTTP, no Docker).

.DESCRIPTION
  Installs Java 21 LTS (Temurin JRE) and PostgreSQL 18, creates the database and user,
  generates per-install secrets, registers the jar as a Windows service (WinSW) that
  starts on boot and restarts on crash, opens the firewall port and waits for the app.

  Safe to re-run: existing installs, the database and saved secrets are reused, so a
  re-run only re-applies config (e.g. a new -Port or -CorsAllowedOrigins).

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\install.ps1 -CorsAllowedOrigins "http://192.168.1.50"

.EXAMPLE
  # Offline server: put the 3 installers in .\installers first
  powershell -ExecutionPolicy Bypass -File .\install.ps1 -CorsAllowedOrigins "http://192.168.1.50" -InstallersDir .\installers
#>
param(
    # Frontend origin(s) as the browser sees them, comma-separated, e.g. "http://192.168.1.50,http://tms-server"
    [Parameter(Mandatory = $true)] [string]$CorsAllowedOrigins,

    [string]$JarPath,                       # default: the single *.jar next to this script
    [string]$InstallRoot   = 'C:\tms',
    [int]   $Port          = 8080,
    [string]$JavaHeap      = '1024m',
    [string]$AdminUsername = 'admin',
    [string]$AdminEmail    = 'admin@example.com',

    # Serve Swagger UI at /swagger-ui.html (keep off on client servers).
    [switch]$EnableSwagger,

    # Folder with pre-downloaded installers (for servers without internet).
    [string]$InstallersDir,

    # Use a PostgreSQL that IT already runs instead of installing one here.
    [switch]$ExternalDatabase,
    [string]$DbUrl,                         # e.g. jdbc:postgresql://10.0.0.5:5432/tms
    [string]$DbUser,
    [string]$DbPassword,

    # Java: latest Temurin 21 LTS patch. The app is compiled for 17, so any 17+ runs it.
    [string]$JreUrl      = 'https://api.adoptium.net/v3/installer/latest/21/ga/windows/x64/jre/hotspot/normal/eclipse',
    # PostgreSQL: keep -PostgresMajor and -PostgresUrl on the same major version.
    [int]   $PostgresMajor = 18,
    [string]$PostgresUrl = 'https://get.enterprisedb.com/postgresql/postgresql-18.7-1-windows-x64.exe',
    [string]$WinSwUrl    = 'https://github.com/winsw/winsw/releases/download/v2.12.0/WinSW-x64.exe'
)

. (Join-Path $PSScriptRoot 'common.ps1')
Assert-Admin
$PgServiceName = "postgresql-x64-$PostgresMajor"

$paths = Get-TmsPaths $InstallRoot
$jarSource = Resolve-Jar $JarPath $PSScriptRoot

if ($ExternalDatabase -and (-not $DbUrl -or -not $DbUser -or -not $DbPassword)) {
    throw '-ExternalDatabase needs -DbUrl, -DbUser and -DbPassword.'
}

# ---------------------------------------------------------------- folders
Write-Step "Creating folders under $InstallRoot"
foreach ($d in @($paths.Root, $paths.App, $paths.JarBackups, $paths.Service, $paths.Config,
                 $paths.Logs, $paths.Downloads, $paths.DbBackups)) {
    New-Item -ItemType Directory -Force -Path $d | Out-Null
}
# config\ and service\ hold secrets in plain text: Administrators + SYSTEM only.
Protect-Directory $paths.Config
Protect-Directory $paths.Service

# Finds an installer in -InstallersDir, otherwise downloads it.
function Get-Installer([string]$Pattern, [string]$Url, [string]$FileName) {
    if ($InstallersDir) {
        $f = Get-ChildItem -Path $InstallersDir -Filter $Pattern -File -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($f) { Unblock-File $f.FullName; return $f.FullName }
    }
    $target = Join-Path $paths.Downloads $FileName
    if (-not (Test-Path $target)) {
        Write-Ok "Downloading $Url"
        [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
        Invoke-WebRequest -Uri $Url -OutFile $target -UseBasicParsing
    }
    Unblock-File $target
    return $target
}

# ---------------------------------------------------------------- settings / secrets
Write-Step 'Loading or generating secrets'
$s = Read-Settings $paths.Settings
if (-not $s.JwtSecret)            { $s.JwtSecret            = New-RandomSecret 48 }
# NEVER regenerate this one: saved SMTP passwords are encrypted with it.
if (-not $s.MailEncryptionSecret) { $s.MailEncryptionSecret = New-RandomSecret 32 }
if (-not $s.IngestApiKey)         { $s.IngestApiKey         = New-RandomSecret 32 }
if (-not $s.AdminSeedPassword)    { $s.AdminSeedPassword    = New-RandomPassword 16 }

if ($ExternalDatabase) {
    $s.DbLocal = $false; $s.DbUrl = $DbUrl; $s.DbUser = $DbUser; $s.DbPassword = $DbPassword
} else {
    $s.DbLocal = $true
    if (-not $s.DbName)          { $s.DbName = 'tms' }
    if (-not $s.DbUser)          { $s.DbUser = 'tms' }
    if (-not $s.DbPassword)      { $s.DbPassword = New-RandomPassword 24 }
    if (-not $s.PgSuperPassword) { $s.PgSuperPassword = New-RandomPassword 24 }
    $s.DbUrl = "jdbc:postgresql://localhost:5432/$($s.DbName)"
}
$s.Port = $Port
$s.CorsAllowedOrigins = $CorsAllowedOrigins
Save-Settings $s $paths.Settings
Write-Ok "Saved to $($paths.Settings)"

# ---------------------------------------------------------------- Java
Write-Step 'Checking Java (17 or newer)'
function Find-Java {
    $candidates = @()
    $candidates += Get-ChildItem "$env:ProgramFiles\Eclipse Adoptium\*\bin\java.exe" -ErrorAction SilentlyContinue |
                   Sort-Object FullName -Descending | ForEach-Object { $_.FullName }
    if ($env:JAVA_HOME) { $candidates += Join-Path $env:JAVA_HOME 'bin\java.exe' }
    $cmd = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($cmd) { $candidates += $cmd.Source }
    foreach ($c in $candidates) {
        if (-not (Test-Path $c)) { continue }
        $v = (Invoke-Native $c @('-version')) -join ' '
        if ($v -match 'version "(\d+)') { if ([int]$Matches[1] -ge 17) { return $c } }
    }
    return $null
}
$java = Find-Java
if (-not $java) {
    $msi = Get-Installer 'OpenJDK*U-jre_x64_windows*.msi' $JreUrl 'temurin-jre.msi'
    Write-Ok 'Installing Temurin JRE'
    $p = Start-Process msiexec.exe -Wait -PassThru -ArgumentList @(
        '/i', "`"$msi`"", 'ADDLOCAL=FeatureMain,FeatureEnvironment,FeatureJavaHome', '/quiet', '/norestart')
    if ($p.ExitCode -notin 0, 3010) { throw "Java installer failed with exit code $($p.ExitCode)" }
    $java = Find-Java
    if (-not $java) { throw 'Java installed but java.exe not found.' }
}
Write-Ok "Using $java"

# ---------------------------------------------------------------- PostgreSQL
if ($s.DbLocal) {
    Write-Step "Checking PostgreSQL $PostgresMajor"
    $pgPrefix = "$env:ProgramFiles\PostgreSQL\$PostgresMajor"
    if (-not (Get-Service $PgServiceName -ErrorAction SilentlyContinue)) {
        $pgExe = Get-Installer "postgresql-$PostgresMajor.*-windows-x64.exe" $PostgresUrl "postgresql-$PostgresMajor-windows-x64.exe"
        Write-Ok "Installing PostgreSQL $PostgresMajor (takes a few minutes)"
        $pgArgs = "--mode unattended --unattendedmodeui none --superpassword $($s.PgSuperPassword) " +
                  "--serverport 5432 --servicename $PgServiceName --enable-components server,commandlinetools " +
                  "--prefix `"$pgPrefix`" --datadir `"$pgPrefix\data`""
        $p = Start-Process $pgExe -Wait -PassThru -ArgumentList $pgArgs
        if ($p.ExitCode -ne 0) { throw "PostgreSQL installer failed with exit code $($p.ExitCode)" }
    } else {
        Write-Ok "$PgServiceName already installed"
    }
    Set-Service $PgServiceName -StartupType Automatic
    Start-Service $PgServiceName

    $psql = Join-Path $pgPrefix 'bin\psql.exe'
    if (-not (Test-Path $psql)) { throw "psql.exe not found at $psql" }
    $s.PgBin = Join-Path $pgPrefix 'bin'
    $s.PgServiceName = $PgServiceName
    Save-Settings $s $paths.Settings

    Write-Step "Creating database '$($s.DbName)' and user '$($s.DbUser)'"
    $env:PGPASSWORD = $s.PgSuperPassword
    try {
        function Sql([string]$q, [string]$db = 'postgres') {
            Invoke-Native $psql @('-h', 'localhost', '-U', 'postgres', '-d', $db, '-v', 'ON_ERROR_STOP=1', '-tAc', $q)
        }
        try { Sql 'SELECT 1' | Out-Null }
        catch {
            throw "Cannot log in as 'postgres'. If PostgreSQL $PostgresMajor was installed before this script, put its " +
                  "superuser password into PgSuperPassword in $($paths.Settings) and re-run.`n$_"
        }
        $roleExists = (Sql "SELECT 1 FROM pg_roles WHERE rolname = '$($s.DbUser)'") -join ''
        if ($roleExists.Trim() -eq '1') {
            Sql "ALTER ROLE $($s.DbUser) WITH LOGIN PASSWORD '$($s.DbPassword)'" | Out-Null
        } else {
            Sql "CREATE ROLE $($s.DbUser) WITH LOGIN PASSWORD '$($s.DbPassword)'" | Out-Null
        }
        $dbExists = (Sql "SELECT 1 FROM pg_database WHERE datname = '$($s.DbName)'") -join ''
        if ($dbExists.Trim() -ne '1') {
            Sql "CREATE DATABASE $($s.DbName) OWNER $($s.DbUser) ENCODING 'UTF8'" | Out-Null
        }
        Write-Ok 'Database ready (tables are created by Flyway on first app start)'
    } finally {
        Remove-Item Env:\PGPASSWORD -ErrorAction SilentlyContinue
    }
}

# ---------------------------------------------------------------- jar + service wrapper
$existing = Get-Service $ServiceId -ErrorAction SilentlyContinue
if ($existing -and $existing.Status -ne 'Stopped') {
    Write-Step 'Stopping existing service'
    Stop-Service $ServiceId -Force
    $existing.WaitForStatus('Stopped', '00:01:00')
}

Write-Step 'Copying jar'
Copy-Item $jarSource $paths.Jar -Force
Write-Ok "$jarSource -> $($paths.Jar)"

Write-Step 'Writing service definition (WinSW)'
if (-not (Test-Path $paths.WinSwExe)) {
    $ws = Get-Installer 'WinSW-x64.exe' $WinSwUrl 'WinSW-x64.exe'
    Copy-Item $ws $paths.WinSwExe -Force
}

function X([string]$v) { [Security.SecurityElement]::Escape($v) }
$envVars = [ordered]@{
    DB_URL                 = $s.DbUrl
    DB_USERNAME            = $s.DbUser
    DB_PASSWORD            = $s.DbPassword
    SERVER_PORT            = "$Port"
    JWT_SECRET             = $s.JwtSecret
    MAIL_ENCRYPTION_SECRET = $s.MailEncryptionSecret
    INGEST_API_KEY         = $s.IngestApiKey
    ADMIN_SEED_USERNAME    = $AdminUsername
    ADMIN_SEED_EMAIL       = $AdminEmail
    ADMIN_SEED_PASSWORD    = $s.AdminSeedPassword
    CORS_ALLOWED_ORIGINS   = $CorsAllowedOrigins
    LOG_LEVEL              = 'INFO'
    SWAGGER_ENABLED        = $(if ($EnableSwagger) { 'true' } else { 'false' })
}
$envXml = ($envVars.GetEnumerator() | ForEach-Object { "  <env name=`"$($_.Key)`" value=`"$(X $_.Value)`" />" }) -join "`r`n"
$depend = if ($s.DbLocal) { "  <depend>$PgServiceName</depend>" } else { '' }

# -Duser.timezone=UTC: Windows may report "Asia/Calcutta", which Postgres rejects at connect time.
# -Dfile.encoding=UTF-8: Java 17 on Windows otherwise defaults to cp1252 (harmless on 18+).
$xml = @"
<service>
  <id>$ServiceId</id>
  <name>TMS Backend</name>
  <description>TMS Backend (Spring Boot jar)</description>
  <executable>$(X $java)</executable>
  <arguments>-Duser.timezone=UTC -Dfile.encoding=UTF-8 -Xms256m -Xmx$JavaHeap -jar "$(X $paths.Jar)"</arguments>
  <workingdirectory>$(X $paths.App)</workingdirectory>
  <startmode>Automatic</startmode>
  <delayedAutoStart>true</delayedAutoStart>
$depend
  <onfailure action="restart" delay="10 sec" />
  <onfailure action="restart" delay="30 sec" />
  <onfailure action="restart" delay="60 sec" />
  <resetfailure>1 hour</resetfailure>
  <stoptimeout>30 sec</stoptimeout>
  <logpath>$(X $paths.Logs)</logpath>
  <log mode="roll-by-size">
    <sizeThreshold>10240</sizeThreshold>
    <keepFiles>10</keepFiles>
  </log>
$envXml
</service>
"@
Set-Content -Path $paths.WinSwXml -Value $xml -Encoding UTF8

if (-not $existing) {
    Invoke-Native $paths.WinSwExe @('install') | Out-Null
    Write-Ok "Service '$ServiceId' registered (auto start, restarts on crash)"
} else {
    # Re-register so changed dependencies/start mode take effect.
    Invoke-Native $paths.WinSwExe @('uninstall') | Out-Null
    Invoke-Native $paths.WinSwExe @('install') | Out-Null
    Write-Ok "Service '$ServiceId' updated"
}

# ---------------------------------------------------------------- firewall
Write-Step "Opening inbound TCP $Port in Windows Firewall"
$ruleName = 'TMS Backend HTTP'
Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule
New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP -LocalPort $Port `
    -Action Allow -Profile Any | Out-Null
Write-Ok 'Done (PostgreSQL port 5432 is NOT opened; it stays local)'

# ---------------------------------------------------------------- start + verify
Write-Step 'Starting service and waiting for the app (first start runs DB migrations)'
Start-Service $ServiceId
if (Wait-TmsPort $Port 240) {
    Write-Ok "App is listening on port $Port"
} else {
    Write-Warn2 "App did not open port $Port within 4 minutes."
    Show-LogTail $paths.Logs
    throw 'Startup failed: check the logs above.'
}

# ---------------------------------------------------------------- summary
$ips = Get-ServerIPv4
Write-Host ''
Write-Host '================ TMS Backend installed ================' -ForegroundColor Green
foreach ($ip in $ips) { Write-Host "  API URL          : http://${ip}:$Port" }
Write-Host "  Admin login      : $AdminUsername / $($s.AdminSeedPassword)   (change it after first login)"
Write-Host "  Gateway ingest key: $($s.IngestApiKey)"
Write-Host '                     -> set this as TMS_INGEST_KEY on the Modbus gateway'
Write-Host "  CORS origins     : $CorsAllowedOrigins"
if ($EnableSwagger) { foreach ($ip in $ips) { Write-Host "  Swagger UI       : http://${ip}:$Port/swagger-ui.html" } }
Write-Host "  Secrets file     : $($paths.Settings)   (BACK THIS UP somewhere safe)"
Write-Host "  Logs             : $($paths.Logs)"
Write-Host "  Manage service   : Restart-Service $ServiceId  /  Get-Service $ServiceId"
Write-Host '========================================================' -ForegroundColor Green
