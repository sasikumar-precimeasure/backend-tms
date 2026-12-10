<#
.SYNOPSIS
  Hosts the TMS frontend (Vite build output) in IIS on Windows Server 2022.

.DESCRIPTION
  Installs IIS and the URL Rewrite module if missing, copies the built "dist"
  folder to C:\tms\frontend (backing up the previous version), writes a
  web.config for single-page-app routing and caching, creates the "TMS" IIS
  site on the given port, opens the firewall and checks the site responds.

  Run it again to deploy a new frontend build: same command, new dist folder.

  Build the frontend BEFORE copying it here, with VITE_API_BASE_URL pointing at
  the backend (e.g. http://172.16.146.32:8080). Vite bakes that URL into the
  files at build time; it cannot be changed on the server afterwards.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\install-frontend.ps1

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\install-frontend.ps1 -DistPath D:\builds\dist -Port 8081
#>
param(
    [string]$DistPath,                      # default: .\dist next to this script
    [int]   $Port        = 80,
    [string]$SiteName    = 'TMS',
    [string]$InstallRoot = 'C:\tms',
    [int]   $KeepBackups = 5,
    [string]$InstallersDir,                 # offline: folder containing rewrite_amd64_en-US.msi
    [string]$RewriteUrl  = 'https://download.microsoft.com/download/1/2/8/128E2E22-C1B9-44A4-BE2A-5859ED1D4592/rewrite_amd64_en-US.msi'
)

. (Join-Path $PSScriptRoot 'common.ps1')
Assert-Admin

if (-not $DistPath) { $DistPath = Join-Path $PSScriptRoot 'dist' }
if (-not (Test-Path (Join-Path $DistPath 'index.html'))) {
    throw "No index.html in '$DistPath'. Copy the frontend's built 'dist' folder next to this script, or pass -DistPath."
}
$DistPath    = (Resolve-Path $DistPath).Path
$sitePath    = Join-Path $InstallRoot 'frontend'
$backupRoot  = Join-Path $InstallRoot 'backups\frontend'
$downloads   = Join-Path $InstallRoot 'downloads'
foreach ($d in @($sitePath, $backupRoot, $downloads)) { New-Item -ItemType Directory -Force -Path $d | Out-Null }

# ---------------------------------------------------------------- IIS
Write-Step 'Checking IIS'
$features = @('Web-Server', 'Web-Static-Content', 'Web-Default-Doc', 'Web-Http-Errors',
              'Web-Stat-Compression', 'Web-Http-Logging', 'Web-Mgmt-Console')
$missing = @(Get-WindowsFeature $features | Where-Object { -not $_.Installed } | ForEach-Object { $_.Name })
if ($missing.Count -gt 0) {
    Write-Ok "Installing: $($missing -join ', ') (takes a few minutes)"
    $r = Install-WindowsFeature -Name $missing
    if (-not $r.Success) { throw 'IIS feature installation failed.' }
    if ($r.RestartNeeded -eq 'Yes') {
        Write-Warn2 'Windows asks for a restart. Restart the server, then run this script again.'
        return
    }
} else {
    Write-Ok 'IIS already installed'
}
Import-Module WebAdministration

# ---------------------------------------------------------------- URL Rewrite
# Needed so a refresh on /dashboard etc. serves index.html instead of a 404.
Write-Step 'Checking IIS URL Rewrite module'
if (-not (Test-Path "$env:windir\System32\inetsrv\rewrite.dll")) {
    $msi = $null
    if ($InstallersDir) {
        $f = Get-ChildItem -Path $InstallersDir -Filter 'rewrite_amd64*.msi' -File -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($f) { $msi = $f.FullName }
    }
    if (-not $msi) {
        $msi = Join-Path $downloads 'rewrite_amd64_en-US.msi'
        if (-not (Test-Path $msi)) {
            Write-Ok "Downloading $RewriteUrl"
            [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
            Invoke-WebRequest -Uri $RewriteUrl -OutFile $msi -UseBasicParsing
        }
    }
    Unblock-File $msi
    Write-Ok 'Installing URL Rewrite 2.1'
    $p = Start-Process msiexec.exe -Wait -PassThru -ArgumentList @('/i', "`"$msi`"", '/quiet', '/norestart')
    if ($p.ExitCode -notin 0, 3010) { throw "URL Rewrite installer failed with exit code $($p.ExitCode)" }
} else {
    Write-Ok 'URL Rewrite already installed'
}

# ---------------------------------------------------------------- backup + copy
if (Test-Path (Join-Path $sitePath 'index.html')) {
    Write-Step 'Backing up current frontend'
    $stamp = Get-Date -Format 'yyyyMMdd-HHmmss'
    $zip = Join-Path $backupRoot "frontend-$stamp.zip"
    Compress-Archive -Path (Join-Path $sitePath '*') -DestinationPath $zip
    Write-Ok $zip
    Get-ChildItem $backupRoot -Filter '*.zip' | Sort-Object LastWriteTime -Descending |
        Select-Object -Skip $KeepBackups | Remove-Item -Force
}

Write-Step "Copying $DistPath -> $sitePath"
# /MIR makes the site folder an exact copy of dist (removes old hashed assets).
# Robocopy exit codes 0-7 mean success; 8+ means failure.
& robocopy.exe $DistPath $sitePath /MIR /R:2 /W:2 /NFL /NDL /NJH /NJS /NP | Out-Null
if ($LASTEXITCODE -ge 8) { throw "robocopy failed with exit code $LASTEXITCODE" }

# Written after the copy, since /MIR would delete it otherwise.
$webConfig = @'
<?xml version="1.0" encoding="UTF-8"?>
<configuration>
  <system.webServer>
    <rewrite>
      <rules>
        <!-- Single-page app: any path that is not a real file serves index.html,
             so React Router can handle it. Missing /assets/* stay a real 404. -->
        <rule name="SPA fallback" stopProcessing="true">
          <match url=".*" />
          <conditions logicalGrouping="MatchAll">
            <add input="{REQUEST_FILENAME}" matchType="IsFile" negate="true" />
            <add input="{REQUEST_FILENAME}" matchType="IsDirectory" negate="true" />
            <add input="{REQUEST_URI}" pattern="^/assets/" negate="true" />
          </conditions>
          <action type="Rewrite" url="/index.html" />
        </rule>
      </rules>
    </rewrite>
    <staticContent>
      <remove fileExtension=".webmanifest" />
      <mimeMap fileExtension=".webmanifest" mimeType="application/manifest+json" />
      <remove fileExtension=".woff2" />
      <mimeMap fileExtension=".woff2" mimeType="font/woff2" />
    </staticContent>
    <httpProtocol>
      <customHeaders>
        <add name="X-Content-Type-Options" value="nosniff" />
      </customHeaders>
    </httpProtocol>
  </system.webServer>
  <!-- index.html must never be cached, so a new deploy shows up immediately. -->
  <location path="index.html">
    <system.webServer>
      <staticContent>
        <clientCache cacheControlMode="DisableCache" />
      </staticContent>
    </system.webServer>
  </location>
  <!-- Vite puts a content hash in every asset file name, so they can be cached for a year. -->
  <location path="assets">
    <system.webServer>
      <staticContent>
        <clientCache cacheControlMode="UseMaxAge" cacheControlMaxAge="365.00:00:00" />
      </staticContent>
    </system.webServer>
  </location>
</configuration>
'@
Set-Content -Path (Join-Path $sitePath 'web.config') -Value $webConfig -Encoding UTF8

# IIS_IUSRS (app pool identities) and IUSR (anonymous user) need read access.
Invoke-Native 'icacls.exe' @($sitePath, '/grant', '*S-1-5-32-568:(OI)(CI)RX', '/grant', '*S-1-5-17:(OI)(CI)RX') | Out-Null

# ---------------------------------------------------------------- IIS site
Write-Step "Configuring IIS site '$SiteName' on port $Port"
# The built-in "Default Web Site" also listens on port 80: stop it instead of deleting it.
$default = Get-Website -Name 'Default Web Site' -ErrorAction SilentlyContinue
if ($default -and $SiteName -ne 'Default Web Site') {
    $usesPort = @($default.Bindings.Collection | Where-Object { $_.bindingInformation -like "*:${Port}:*" }).Count -gt 0
    if ($usesPort) {
        if ($default.State -ne 'Stopped') { Stop-Website -Name 'Default Web Site' }
        Set-ItemProperty 'IIS:\Sites\Default Web Site' -Name serverAutoStart -Value $false
        Write-Ok "Stopped 'Default Web Site' (it also used port $Port)"
    }
}

$poolPath = "IIS:\AppPools\$SiteName"
if (-not (Test-Path $poolPath)) { New-WebAppPool -Name $SiteName | Out-Null }
Set-ItemProperty $poolPath -Name managedRuntimeVersion -Value ''   # static files only, no .NET

if (Get-Website -Name $SiteName -ErrorAction SilentlyContinue) {
    Set-ItemProperty "IIS:\Sites\$SiteName" -Name physicalPath -Value $sitePath
    Set-ItemProperty "IIS:\Sites\$SiteName" -Name applicationPool -Value $SiteName
    Set-ItemProperty "IIS:\Sites\$SiteName" -Name bindings -Value @{ protocol = 'http'; bindingInformation = "*:${Port}:" }
    Write-Ok 'Site updated'
} else {
    New-Website -Name $SiteName -PhysicalPath $sitePath -Port $Port -ApplicationPool $SiteName | Out-Null
    Write-Ok 'Site created'
}
Set-ItemProperty "IIS:\Sites\$SiteName" -Name serverAutoStart -Value $true
if ((Get-Website -Name $SiteName).State -ne 'Started') { Start-Website -Name $SiteName }

# ---------------------------------------------------------------- firewall
Write-Step "Opening inbound TCP $Port in Windows Firewall"
$ruleName = 'TMS Frontend HTTP'
Get-NetFirewallRule -DisplayName $ruleName -ErrorAction SilentlyContinue | Remove-NetFirewallRule
New-NetFirewallRule -DisplayName $ruleName -Direction Inbound -Protocol TCP -LocalPort $Port `
    -Action Allow -Profile Any | Out-Null

# ---------------------------------------------------------------- verify
Write-Step 'Checking the site'
$base = if ($Port -eq 80) { 'http://localhost' } else { "http://localhost:$Port" }
foreach ($path in @('/', '/some/deep/link')) {
    try {
        $r = Invoke-WebRequest -Uri "$base$path" -UseBasicParsing -TimeoutSec 15
        if ($r.StatusCode -eq 200 -and $r.Content -match '<div id="root"') { Write-Ok "$path -> 200 (index.html)" }
        else { Write-Warn2 "$path -> $($r.StatusCode), but the page does not look like the app" }
    } catch {
        throw "Request to $base$path failed: $($_.Exception.Message)"
    }
}

# ---------------------------------------------------------------- summary
$suffix = if ($Port -eq 80) { '' } else { ":$Port" }
Write-Host ''
Write-Host '================ TMS Frontend deployed ================' -ForegroundColor Green
foreach ($ip in Get-ServerIPv4) { Write-Host "  Frontend URL : http://$ip$suffix" }
Write-Host "  Files        : $sitePath"
Write-Host "  Backups      : $backupRoot"
Write-Host ''
Write-Host '  The backend must allow this origin (CORS). If not done yet, run:' -ForegroundColor Yellow
Write-Host "  .\install.ps1 -CorsAllowedOrigins `"http://<official-ip>$suffix`""
Write-Host '========================================================' -ForegroundColor Green
