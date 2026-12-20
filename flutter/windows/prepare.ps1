# Resolve the same locked dependencies for a checkout, CI or a trial build.
$ErrorActionPreference = 'Stop'
Push-Location (Split-Path $PSScriptRoot)
try {
    $log = flutter.bat pub get --enforce-lockfile 2>&1
    if (!$LASTEXITCODE) { $log; return }
    if (!($log -match 'Building with plugins requires symlink support')) {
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
        if (!(Test-Path -LiteralPath $link)) {
            New-Item -ItemType Junction -Path $link -Target $plugin.path | Out-Null
            Write-Host "Linked Windows plugin: $($plugin.name)"
        }
    }
    flutter.bat pub get --enforce-lockfile
    if ($LASTEXITCODE) { throw 'Flutter could not use the resolved Windows plugins' }
} finally {
    Pop-Location
}
