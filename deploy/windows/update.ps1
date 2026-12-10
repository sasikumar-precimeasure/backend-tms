<#
.SYNOPSIS
  Deploys a new TMS Backend jar on a server already set up by install.ps1.

.DESCRIPTION
  Backs up the database (pg_dump) and the current jar, swaps in the new jar,
  restarts the service and waits for it. Flyway applies new DB migrations on start.

.EXAMPLE
  powershell -ExecutionPolicy Bypass -File .\update.ps1 -JarPath .\tms-backend-0.0.2.jar
#>
param(
    [string]$JarPath,                 # default: the single *.jar next to this script
    [string]$InstallRoot = 'C:\tms',
    [switch]$SkipDbBackup,
    [int]   $KeepBackups = 10
)

. (Join-Path $PSScriptRoot 'common.ps1')
Assert-Admin

$paths = Get-TmsPaths $InstallRoot
if (-not (Test-Path $paths.Settings)) { throw "No install found at $InstallRoot (run install.ps1 first)." }
$s = Read-Settings $paths.Settings
$jarSource = Resolve-Jar $JarPath $PSScriptRoot
$stamp = Get-Date -Format 'yyyyMMdd-HHmmss'

function Remove-OldFiles([string]$Dir, [string]$Filter) {
    Get-ChildItem $Dir -Filter $Filter -File | Sort-Object LastWriteTime -Descending |
        Select-Object -Skip $KeepBackups | Remove-Item -Force
}

# ---------------------------------------------------------------- DB backup
if ($s.DbLocal -and -not $SkipDbBackup) {
    Write-Step 'Backing up database (new migrations may change it)'
    $dump = Join-Path $paths.DbBackups "tms-$stamp.dump"
    $env:PGPASSWORD = $s.DbPassword
    try {
        Invoke-Native (Join-Path $s.PgBin 'pg_dump.exe') @(
            '-h', 'localhost', '-U', $s.DbUser, '-d', $s.DbName, '-F', 'c', '-f', $dump) | Out-Null
    } finally { Remove-Item Env:\PGPASSWORD -ErrorAction SilentlyContinue }
    Write-Ok $dump
    Remove-OldFiles $paths.DbBackups '*.dump'
} elseif (-not $s.DbLocal) {
    Write-Warn2 'External database: make sure IT has a fresh backup before continuing.'
}

# ---------------------------------------------------------------- swap jar
Write-Step 'Stopping service'
Stop-Service $ServiceId -Force
(Get-Service $ServiceId).WaitForStatus('Stopped', '00:01:00')

$jarBackup = Join-Path $paths.JarBackups "tms-backend-$stamp.jar"
if (Test-Path $paths.Jar) { Copy-Item $paths.Jar $jarBackup -Force; Write-Ok "Old jar -> $jarBackup" }
Remove-OldFiles $paths.JarBackups '*.jar'

Copy-Item $jarSource $paths.Jar -Force
Write-Ok "New jar: $jarSource"

# ---------------------------------------------------------------- start + verify
Write-Step 'Starting service'
Start-Service $ServiceId
if (Wait-TmsPort ([int]$s.Port) 240) {
    Write-Host "Update OK - app listening on port $($s.Port)" -ForegroundColor Green
} else {
    Show-LogTail $paths.Logs
    Write-Host ''
    Write-Host 'Update FAILED. To roll back:' -ForegroundColor Red
    Write-Host "  Stop-Service $ServiceId"
    Write-Host "  Copy-Item '$jarBackup' '$($paths.Jar)' -Force"
    if ($s.DbLocal -and -not $SkipDbBackup) {
        Write-Host '  # only if the new version already migrated the DB:'
        Write-Host "  `$env:PGPASSWORD='<PgSuperPassword from settings.json>'"
        Write-Host "  & '$($s.PgBin)\pg_restore.exe' -h localhost -U postgres -d $($s.DbName) --clean --if-exists '$dump'"
    }
    Write-Host "  Start-Service $ServiceId"
    throw 'Startup failed after update.'
}
