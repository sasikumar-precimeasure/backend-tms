# Shared helpers for install.ps1 / update.ps1 (Windows Server 2022, PowerShell 5.1).
# Keep this file ASCII-only: Windows PowerShell 5.1 reads BOM-less scripts as ANSI.

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'   # Invoke-WebRequest is ~10x slower with the progress bar on

$ServiceId     = 'tms-backend'

function Get-TmsPaths([string]$Root) {
    [pscustomobject]@{
        Root       = $Root
        App        = Join-Path $Root 'app'
        Jar        = Join-Path $Root 'app\tms-backend.jar'
        JarBackups = Join-Path $Root 'app\backups'
        Service    = Join-Path $Root 'service'
        WinSwExe   = Join-Path $Root "service\$ServiceId.exe"
        WinSwXml   = Join-Path $Root "service\$ServiceId.xml"
        Config     = Join-Path $Root 'config'
        Settings   = Join-Path $Root 'config\settings.json'
        Logs       = Join-Path $Root 'logs'
        Downloads  = Join-Path $Root 'downloads'
        DbBackups  = Join-Path $Root 'backups\db'
    }
}

function Write-Step([string]$Message) { Write-Host "==> $Message" -ForegroundColor Cyan }
function Write-Ok([string]$Message)   { Write-Host "    $Message" -ForegroundColor Green }
function Write-Warn2([string]$Message){ Write-Host "    WARNING: $Message" -ForegroundColor Yellow }

function Assert-Admin {
    $id = [Security.Principal.WindowsIdentity]::GetCurrent()
    $p  = New-Object Security.Principal.WindowsPrincipal($id)
    if (-not $p.IsInRole([Security.Principal.WindowsBuiltInRole]::Administrator)) {
        throw 'Run this script from an elevated PowerShell (Run as Administrator).'
    }
}

# Runs a native exe, captures stdout+stderr, throws on non-zero exit.
# (PS 5.1 turns native stderr into terminating errors under ErrorActionPreference=Stop.)
function Invoke-Native([string]$Exe, [string[]]$ArgList) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try { $out = & $Exe @ArgList 2>&1 | ForEach-Object { "$_" } }
    finally { $ErrorActionPreference = $prev }
    if ($LASTEXITCODE -ne 0) {
        throw "'$Exe $($ArgList -join ' ')' exited with code $LASTEXITCODE`n$($out -join "`n")"
    }
    return $out
}

function New-RandomSecret([int]$Bytes = 32) {
    $b = New-Object byte[] $Bytes
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    [Convert]::ToBase64String($b)
}

# Alphanumeric only, so it is safe inside SQL literals, JDBC, XML and command lines.
function New-RandomPassword([int]$Length = 24) {
    $chars = 'ABCDEFGHJKLMNPQRSTUVWXYZabcdefghijkmnopqrstuvwxyz23456789'.ToCharArray()
    $b = New-Object byte[] $Length
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b)
    -join ($b | ForEach-Object { $chars[$_ % $chars.Length] })
}

# Directory readable only by Administrators and SYSTEM (the service runs as LocalSystem).
function Protect-Directory([string]$Path) {
    Invoke-Native 'icacls.exe' @($Path, '/inheritance:r',
        '/grant:r', '*S-1-5-32-544:(OI)(CI)F',
        '/grant:r', '*S-1-5-18:(OI)(CI)F') | Out-Null
}

function Read-Settings([string]$Path) {
    $h = @{}
    if (Test-Path $Path) {
        (Get-Content $Path -Raw | ConvertFrom-Json).PSObject.Properties |
            ForEach-Object { $h[$_.Name] = $_.Value }
    }
    return $h
}

function Save-Settings([hashtable]$Settings, [string]$Path) {
    $Settings | ConvertTo-Json | Set-Content -Path $Path -Encoding ASCII
}

# Picks the Spring Boot fat jar (never the "-plain" jar Gradle also produces).
function Resolve-Jar([string]$JarPath, [string]$SearchDir) {
    if ($JarPath) {
        if (-not (Test-Path $JarPath)) { throw "Jar not found: $JarPath" }
        return (Resolve-Path $JarPath).Path
    }
    $found = @(Get-ChildItem -Path $SearchDir -Filter '*.jar' -File |
               Where-Object { $_.Name -notlike '*-plain.jar' })
    if ($found.Count -eq 0) { throw "No .jar found in $SearchDir. Pass -JarPath." }
    if ($found.Count -gt 1) { throw "Several jars in $SearchDir ($($found.Name -join ', ')). Pass -JarPath." }
    return $found[0].FullName
}

function Wait-TmsPort([int]$Port, [int]$TimeoutSec = 180) {
    $deadline = (Get-Date).AddSeconds($TimeoutSec)
    while ((Get-Date) -lt $deadline) {
        $c = New-Object Net.Sockets.TcpClient
        try { $c.Connect('127.0.0.1', $Port); return $true }
        catch { Start-Sleep -Seconds 3 }
        finally { $c.Dispose() }
    }
    return $false
}

function Show-LogTail([string]$LogDir, [int]$Lines = 40) {
    foreach ($name in @("$ServiceId.out.log", "$ServiceId.err.log", "$ServiceId.wrapper.log")) {
        $f = Join-Path $LogDir $name
        if (Test-Path $f) {
            Write-Host "----- last $Lines lines of $f -----" -ForegroundColor Yellow
            Get-Content $f -Tail $Lines
        }
    }
}

function Get-ServerIPv4 {
    @(Get-NetIPAddress -AddressFamily IPv4 -ErrorAction SilentlyContinue |
      Where-Object { $_.IPAddress -ne '127.0.0.1' -and $_.IPAddress -notlike '169.254.*' } |
      Select-Object -ExpandProperty IPAddress)
}
