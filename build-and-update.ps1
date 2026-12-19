param(
    [string]$TargetDir = 'D:\SyncWave',
    [switch]$SkipAndroid,
    [switch]$Launch
)

$ErrorActionPreference = 'Stop'
$root = $PSScriptRoot
$parent = Split-Path $root -Parent

if (-not $env:JAVA_HOME -or -not (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) {
    $localJdk = Join-Path $parent 'jdk'
    if (Test-Path (Join-Path $localJdk 'bin\javac.exe')) {
        $env:JAVA_HOME = $localJdk
        Write-Host "[env] JAVA_HOME = $env:JAVA_HOME"
    }
}
if (-not $env:ANDROID_HOME -and -not $env:ANDROID_SDK_ROOT) {
    $localSdk = Join-Path $parent 'sdk'
    if (Test-Path (Join-Path $localSdk 'platforms')) {
        $env:ANDROID_HOME = $localSdk
        Write-Host "[env] ANDROID_HOME = $env:ANDROID_HOME"
    }
}

Push-Location $root
try {
    if (-not $SkipAndroid -and ($env:ANDROID_HOME -or $env:ANDROID_SDK_ROOT)) {
        Write-Host '[1/3] Building Android APK...'
        & npm run android
        if ($LASTEXITCODE -ne 0) { throw "npm run android failed ($LASTEXITCODE)" }
    } else {
        Write-Host '[1/3] Skipping Android build.'
    }

    Write-Host '[2/3] Building Windows app image...'
    & npm run windows
    if ($LASTEXITCODE -ne 0) { throw "npm run windows failed ($LASTEXITCODE)" }
} finally {
    Pop-Location
}

$srcDir = Join-Path $root 'build\windows\SyncWave'
foreach ($req in 'SyncWave.exe', 'app\syncwave.jar', 'runtime\bin\java.dll') {
    if (-not (Test-Path -LiteralPath (Join-Path $srcDir $req) -PathType Leaf)) {
        throw "Build output incomplete: missing $req"
    }
}

Write-Host "[3/3] Updating $TargetDir ..."
$wasRunning = $false
$procs = Get-Process -Name 'SyncWave' -ErrorAction SilentlyContinue
if ($procs) {
    foreach ($p in $procs) {
        if ($p.Path -and $p.Path.StartsWith($TargetDir, [StringComparison]::OrdinalIgnoreCase)) { $wasRunning = $true }
        Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
    }
    Start-Sleep -Milliseconds 600
}

if (-not (Test-Path -LiteralPath $TargetDir)) {
    New-Item -ItemType Directory -Path $TargetDir -Force | Out-Null
}

$parts = @('app', 'runtime', 'SyncWave.exe', 'README.md', 'THIRD_PARTY.md')
$backup = Join-Path $TargetDir ('.syncwave-backup-' + [guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $backup -Force | Out-Null
$movedOld = @()
$copiedNew = @()

try {
    foreach ($name in $parts) {
        $src = Join-Path $srcDir $name
        if (-not (Test-Path -LiteralPath $src)) { continue }
        $dst = Join-Path $TargetDir $name
        if (Test-Path -LiteralPath $dst) {
            Move-Item -LiteralPath $dst -Destination (Join-Path $backup $name)
            $movedOld += $name
        }
        Copy-Item -LiteralPath $src -Destination $dst -Recurse -Force
        $copiedNew += $name
    }
    Remove-Item -LiteralPath $backup -Recurse -Force -ErrorAction SilentlyContinue
    Write-Host "Done! Updated $TargetDir"
} catch {
    foreach ($name in $copiedNew) {
        Remove-Item -LiteralPath (Join-Path $TargetDir $name) -Recurse -Force -ErrorAction SilentlyContinue
    }
    foreach ($name in $movedOld) {
        Move-Item -LiteralPath (Join-Path $backup $name) -Destination (Join-Path $TargetDir $name) -ErrorAction SilentlyContinue
    }
    throw
}

if ($Launch -or $wasRunning) {
    Start-Process -FilePath (Join-Path $TargetDir 'SyncWave.exe')
}
