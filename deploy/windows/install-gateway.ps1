<#
.SYNOPSIS
  Installs (or updates) the TMS Modbus gateway as a Windows service on the same
  server as the backend.

.DESCRIPTION
  Installs Node.js LTS if missing, copies the built gateway to
  C:\tms\gateway\app, installs its production dependencies, and registers the
  "tms-gateway" Windows service (WinSW) that starts on boot and restarts on
  crash. The ingest key and backend port are read from the backend's
  C:\tms\config\settings.json, so run install.ps1 first.

  The gateway listens on 0.0.0.0:<Port> because users' browsers call it
  directly (VITE_MODBUS_GATEWAY_URL). Changes and hardware commands still need
  a logged-in user with write permission (checked against the backend).

  The device configuration saved from the website lives in
  C:\tms\gateway\data and is kept across updates.

  Run it again with a new build to update the gateway.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\install-gateway.ps1
#>
param(
    [string]$SourceDir,                     # default: .\gateway next to this script
    [int]   $Port        = 4000,
    [string]$InstallRoot = 'C:\tms',
    [string]$InstallersDir,                 # offline: folder containing node-v*-x64.msi
    [string]$NodeUrl     = 'https://nodejs.org/dist/v24.24.0/node-v24.24.0-x64.msi'
)

. (Join-Path $PSScriptRoot 'common.ps1')
Assert-Admin

$GatewayServiceId = 'tms-gateway'
$paths   = Get-TmsPaths $InstallRoot
$appDir  = Join-Path $InstallRoot 'gateway\app'
$dataDir = Join-Path $InstallRoot 'gateway\data'
$logDir  = Join-Path $InstallRoot 'logs\gateway'
$wsExe   = Join-Path $paths.Service "$GatewayServiceId.exe"
$wsXml   = Join-Path $paths.Service "$GatewayServiceId.xml"

if (-not $SourceDir) { $SourceDir = Join-Path $PSScriptRoot 'gateway' }
$entry = 'dist\server\src\server.js'
if (-not (Test-Path (Join-Path $SourceDir $entry)) -or -not (Test-Path (Join-Path $SourceDir 'package.json'))) {
    throw "'$SourceDir' must contain package.json, package-lock.json and $entry (from 'npm run build' in tms/server)."
}
$SourceDir = (Resolve-Path $SourceDir).Path

# ---------------------------------------------------------------- backend settings
Write-Step 'Reading backend settings'
if (-not (Test-Path $paths.Settings)) { throw "No backend install found ($($paths.Settings)). Run install.ps1 first." }
$s = Read-Settings $paths.Settings
if (-not $s.IngestApiKey) { throw "IngestApiKey missing from $($paths.Settings)." }
$backendPort = if ($s.Port) { [int]$s.Port } else { 8080 }
Write-Ok "Backend: http://127.0.0.1:$backendPort (ingest key taken from settings.json)"

foreach ($d in @($appDir, $dataDir, $logDir, $paths.Downloads)) { New-Item -ItemType Directory -Force -Path $d | Out-Null }

# ---------------------------------------------------------------- Node.js
Write-Step 'Checking Node.js (20 or newer)'
function Find-Node {
    foreach ($c in @("$env:ProgramFiles\nodejs\node.exe", (Get-Command node.exe -ErrorAction SilentlyContinue).Source)) {
        if (-not $c -or -not (Test-Path $c)) { continue }
        $v = (Invoke-Native $c @('--version')) -join ''
        if ($v -match '^v(\d+)\.' -and [int]$Matches[1] -ge 20) { return $c }
    }
    return $null
}
$node = Find-Node
if (-not $node) {
    $msi = $null
    if ($InstallersDir) {
        $f = Get-ChildItem -Path $InstallersDir -Filter 'node-v*-x64.msi' -File -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($f) { $msi = $f.FullName }
    }
    if (-not $msi) {
        $msi = Join-Path $paths.Downloads 'node-x64.msi'
        if (-not (Test-Path $msi)) {
            Write-Ok "Downloading $NodeUrl"
            [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
            Invoke-WebRequest -Uri $NodeUrl -OutFile $msi -UseBasicParsing
        }
    }
    Unblock-File $msi
    Write-Ok 'Installing Node.js'
    $p = Start-Process msiexec.exe -Wait -PassThru -ArgumentList @('/i', "`"$msi`"", '/quiet', '/norestart')
    if ($p.ExitCode -notin 0, 3010) { throw "Node.js installer failed with exit code $($p.ExitCode)" }
    $node = Find-Node
    if (-not $node) { throw 'Node.js installed but node.exe not found.' }
}
$npm = Join-Path (Split-Path $node) 'npm.cmd'
Write-Ok "Using $node ($((Invoke-Native $node @('--version')) -join ''))"

# ---------------------------------------------------------------- stop + copy
$existing = Get-Service $GatewayServiceId -ErrorAction SilentlyContinue
if ($existing -and $existing.Status -ne 'Stopped') {
    Write-Step 'Stopping existing gateway service'
    Stop-Service $GatewayServiceId -Force
    $existing.WaitForStatus('Stopped', '00:01:00')
}

Write-Step "Copying gateway to $appDir"
# /XD node_modules: never copy the dev machine's node_modules, and keep the
# server's own (reinstalled below) instead of deleting it.
& robocopy.exe $SourceDir $appDir /MIR /XD node_modules /R:2 /W:2 /NFL /NDL /NJH /NJS /NP | Out-Null
if ($LASTEXITCODE -ge 8) { throw "robocopy failed with exit code $LASTEXITCODE" }

Write-Step 'Installing gateway dependencies (npm ci --omit=dev)'
Push-Location $appDir
try {
    $lock = if (Test-Path 'package-lock.json') { 'ci' } else { 'install' }
    Invoke-Native $npm @($lock, '--omit=dev', '--no-audit', '--no-fund') | Out-Null
} finally { Pop-Location }
Write-Ok 'Done'

# ---------------------------------------------------------------- service
Write-Step 'Writing service definition (WinSW)'
if (-not (Test-Path $wsExe)) {
    # Same WinSW binary the backend service uses.
    if (Test-Path $paths.WinSwExe) { Copy-Item $paths.WinSwExe $wsExe -Force }
    else { throw "WinSW not found at $($paths.WinSwExe). Run install.ps1 first." }
}

function X([string]$v) { [Security.SecurityElement]::Escape($v) }
$envVars = [ordered]@{
    NODE_ENV        = 'production'
    GATEWAY_HOST    = '0.0.0.0'
    GATEWAY_PORT    = "$Port"
    TMS_BACKEND_URL = "http://127.0.0.1:$backendPort"
    TMS_INGEST_KEY  = $s.IngestApiKey
    DATA_DIR        = $dataDir
    LOG_DIR         = $logDir
    LOG_LEVEL       = 'info'
}
$envXml = ($envVars.GetEnumerator() | ForEach-Object { "  <env name=`"$($_.Key)`" value=`"$(X $_.Value)`" />" }) -join "`r`n"

# No <depend> on tms-backend on purpose: that would make restarting the backend
# stop the gateway too. The gateway retries its pushes until the backend is up.
$xml = @"
<service>
  <id>$GatewayServiceId</id>
  <name>TMS Modbus Gateway</name>
  <description>TMS Modbus gateway (Node.js) - polls Modbus TCP devices and pushes readings to the backend</description>
  <executable>$(X $node)</executable>
  <arguments>"$(X (Join-Path $appDir $entry))"</arguments>
  <workingdirectory>$(X $appDir)</workingdirectory>
  <startmode>Automatic</startmode>
  <delayedAutoStart>true</delayedAutoStart>
  <onfailure action="restart" delay="10 sec" />
  <onfailure action="restart" delay="30 sec" />
  <onfailure action="restart" delay="60 sec" />
  <resetfailure>1 hour</resetfailure>
  <stoptimeout>15 sec</stoptimeout>
  <logpath>$(X $logDir)</logpath>
  <log mode="roll-by-size">
    <sizeThreshold>10240</sizeThreshold>
    <keepFiles>10</keepFiles>
  </log>
$envXml
</service>
"@
Set-Content -Path $wsXml -Value $xml -Encoding UTF8

if ($existing) { Invoke-Native $wsExe @('uninstall') | Out-Null }
Invoke-Native $wsExe @('install') | Out-Null
Write-Ok "Service '$GatewayServiceId' registered (auto start, restarts on crash)"

# ---------------------------------------------------------------- firewall
Write-Step "Opening inbound TCP $Port in Windows Firewall"
$ruleName = 'TMS Modbus Gateway'
Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule
New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP -LocalPort $Port `
    -Action Allow -Profile Any | Out-Null
Write-Ok 'Done'

# ---------------------------------------------------------------- start + verify
Write-Step 'Starting gateway'
Start-Service $GatewayServiceId
$ok = (Wait-TmsPort $Port 60)
if ($ok) {
    try {
        $r = Invoke-WebRequest -Uri "http://127.0.0.1:$Port/api/live" -UseBasicParsing -TimeoutSec 10
        Write-Ok "GET /api/live -> $($r.StatusCode)"
    } catch {
        $ok = $false
        Write-Warn2 "Port $Port is open but /api/live failed: $($_.Exception.Message)"
    }
}
if (-not $ok) {
    foreach ($f in Get-ChildItem $logDir -File -ErrorAction SilentlyContinue | Sort-Object LastWriteTime -Descending | Select-Object -First 3) {
        Write-Host "----- last 30 lines of $($f.FullName) -----" -ForegroundColor Yellow
        Get-Content $f.FullName -Tail 30
    }
    throw 'Gateway did not start: check the logs above.'
}

# ---------------------------------------------------------------- summary
Write-Host ''
Write-Host '================ TMS Modbus Gateway installed ================' -ForegroundColor Green
foreach ($ip in Get-ServerIPv4) { Write-Host "  Gateway URL : http://${ip}:$Port" }
Write-Host "  Pushes to   : http://127.0.0.1:$backendPort (ingest key from settings.json)"
Write-Host "  Device config: $dataDir   (kept across updates)"
Write-Host "  Logs        : $logDir"
Write-Host "  Manage      : Restart-Service $GatewayServiceId  /  Get-Service $GatewayServiceId"
Write-Host ''
Write-Host '  Next: open the website > Settings, enter the Modbus devices, and Connect.' -ForegroundColor Yellow
Write-Host '  The server must reach each device IP on TCP 502:  Test-NetConnection <device-ip> -Port 502'
Write-Host '===============================================================' -ForegroundColor Green
