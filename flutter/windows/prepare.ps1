# CI checks the lockfile against the pinned SDK. Local builds use flutter pub get.
param([switch]$EnforceLockfile)
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot)
try {
    $arguments = @('pub', 'get')
    if ($EnforceLockfile) { $arguments += '--enforce-lockfile' }
    $log = flutter.bat @arguments 2>&1
    $retry = $LASTEXITCODE -ne 0
    if ($retry -and !($log -match 'Building with plugins requires symlink support')) {
        $log
        throw 'Flutter dependency resolution failed'
    }

    # Flutter has already written the resolved plugin list. A local NTFS
    # junction can point at the same package on non-developer desktops.
    $plugins = Get-Content .flutter-plugins-dependencies -Raw | ConvertFrom-Json
    $links = Join-Path $PSScriptRoot 'flutter/ephemeral/.plugin_symlinks'
    [void][IO.Directory]::CreateDirectory($links)
    foreach ($plugin in $plugins.plugins.windows) {
        $link = Join-Path $links $plugin.name
        $target = [IO.Path]::TrimEndingDirectorySeparator($plugin.path)
        $item = Get-Item -LiteralPath $link -Force -ErrorAction SilentlyContinue
        # pub get can leave the dependency list unchanged when only the
        # generated plugin directory was cleaned or its junction went stale.
        if ($item.LinkType -eq 'Junction' -and $item.LinkTarget -ne $target) {
            $item.Delete() # Only the junction, never the package cache.
            $item = $null
        }
        if (!$item) {
            New-Item -ItemType Junction -Path $link -Target $target | Out-Null
            Write-Host "Linked Windows plugin: $($plugin.name)"
        }
    }
    if ($retry) {
        flutter.bat @arguments
        if ($LASTEXITCODE) { throw 'Flutter could not use the resolved Windows plugins' }
    } else {
        $log
    }
} finally {
    Pop-Location
}
