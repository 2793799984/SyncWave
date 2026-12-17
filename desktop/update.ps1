# Runs from a separate working directory after the desktop process exits.
$ErrorActionPreference = 'Stop'
$root = (Resolve-Path -LiteralPath $env:SW_APP_ROOT).ProviderPath
$zip = (Resolve-Path -LiteralPath $env:SW_ARCHIVE).ProviderPath
$work = Join-Path $root ('.syncwave-update-' + [guid]::NewGuid().ToString('N'))
$backup = Join-Path $work 'previous'
$next = Join-Path $work 'SyncWave'
$old = @()
$installed = @()
function Get-CheckedChild($parent, $name) {
    $child = Join-Path $parent $name
    if ([IO.Path]::GetDirectoryName([IO.Path]::GetFullPath($child)) -ne $parent) { throw 'Invalid path' }
    if (Test-Path -LiteralPath $child) {
        $item = Get-Item -LiteralPath $child -Force
        if ($item.Attributes -band [IO.FileAttributes]::ReparsePoint) { throw 'Invalid link' }
    }
    return $child
}
try {
    if (-not (Test-Path -LiteralPath (Join-Path $root 'app\syncwave.jar') -PathType Leaf)) { throw 'Invalid application folder' }
    $app = Get-Process -Id ([int]$env:SW_PARENT_PID) -ErrorAction SilentlyContinue
    if ($app -and -not $app.WaitForExit(60000)) { throw 'Application still running' }
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $stream = [IO.File]::Open($zip,'Open','Read','Read')
    try {
        $hasher = [Security.Cryptography.SHA256]::Create()
        try { $hash = [BitConverter]::ToString($hasher.ComputeHash($stream)).Replace('-','') }
        finally { $hasher.Dispose() }
        if ($hash -ne $env:SW_ARCHIVE_HASH) { throw 'Checksum mismatch' }
        [IO.Directory]::CreateDirectory($backup) | Out-Null
        [IO.Compression.ZipFile]::ExtractToDirectory($zip,$work)
    } finally { $stream.Dispose() }
    foreach ($file in 'SyncWave.exe','app\syncwave.jar','runtime\bin\java.dll') {
        if (-not (Test-Path -LiteralPath (Join-Path $next $file) -PathType Leaf)) { throw 'Incomplete archive' }
    }
    $parts = @('app','runtime','SyncWave.exe','README.md','THIRD_PARTY.md')
    foreach ($name in $parts) {
        $src = Get-CheckedChild $next $name
        if (-not (Test-Path -LiteralPath $src)) { continue }
        $target = Get-CheckedChild $root $name
        if (Test-Path -LiteralPath $target) {
            Move-Item -LiteralPath $target -Destination (Get-CheckedChild $backup $name)
            $old += $name
        }
        Move-Item -LiteralPath $src -Destination $target
        $installed += $name
    }
    Set-Content -LiteralPath ($zip + '.status') -Value 'OK'
} catch {
    $reason = $_.Exception.Message
    foreach ($name in $installed) {
        Move-Item -LiteralPath (Get-CheckedChild $root $name) -Destination (Get-CheckedChild $next $name)
    }
    foreach ($name in $old) {
        Move-Item -LiteralPath (Get-CheckedChild $backup $name) -Destination (Get-CheckedChild $root $name)
    }
    Set-Content -LiteralPath ($zip + '.status') -Value $reason
    exit 1
}
