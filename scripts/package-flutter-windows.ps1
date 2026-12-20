# Run from package-trial.sh. CPack and WiX 3 must be on PATH.
param([Parameter(Mandatory)][string]$ProductVersion)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot
$dist = Join-Path $root 'dist'
$env:IEY_PRODUCT_VERSION = $ProductVersion
$env:IEY_UPGRADE_GUID = 'CB1D7F05-31FE-45DA-AD16-B6331F4E607A'
$upgradeCode = "{$env:IEY_UPGRADE_GUID}"

# Local product versions restart at 1 for the next channel. MSI compares the
# independent 1.1.N version against all installed products in this family.
function Get-PreviousVersions {
    $installer = New-Object -ComObject WindowsInstaller.Installer
    $products = $installer.RelatedProducts($upgradeCode)
    $get = [Reflection.BindingFlags]::GetProperty
    $count = $products.GetType().InvokeMember('Count', $get, $null, $products, $null)
    for ($i = 0; $i -lt $count; $i++) {
        $code = $products.GetType().InvokeMember('Item', $get, $null, $products, @($i))
        $installer.ProductInfo($code, 'VersionString')
    }
    foreach ($msi in Get-ChildItem -LiteralPath $dist -File -Filter 'IEY-*-Windows-x64.msi') {
        $database = $installer.OpenDatabase($msi.FullName, 0)
        $view = $database.OpenView('SELECT * FROM Property')
        $view.Execute()
        $properties = @{}
        while ($row = $view.Fetch()) {
            $properties[$row.StringData(1)] = $row.StringData(2)
        }
        $view.Close()
        if ($properties.UpgradeCode -and [guid]$properties.UpgradeCode -eq [guid]$upgradeCode) { $properties.ProductVersion }
    }
}

function Test-Installer([string]$Path, [string]$Bundle, [string]$Stage) {
    # WiX uses internal IDs for extracted files. Recover the actual installation
    # paths before checking the bytes, so moving a DLL also fails verification.
    $wxs = Join-Path $Stage 'package.wxs'
    dark.exe -nologo -x (Join-Path $Stage 'unpacked') -o $wxs $Path
    if ($LASTEXITCODE) { throw 'Could not extract the MSI' }
    [xml]$xml = Get-Content -LiteralPath $wxs -Raw
    $product = $xml.Wix.Product
    if ($product.Version -ne "1.1.$env:IEY_INSTALLER_BUILD" -or
        [guid]$product.UpgradeCode -ne [guid]$upgradeCode) {
        throw 'Unexpected MSI upgrade identity'
    }

    $pending = @{}
    foreach ($file in Get-ChildItem -LiteralPath $Bundle -File -Recurse -Force) {
        $pending[[IO.Path]::GetRelativePath($Bundle, $file.FullName)] = $file.FullName
    }
    $total = $pending.Count
    $extracted = Join-Path $Stage 'verified'
    foreach ($file in $xml.SelectNodes("//*[local-name()='File']")) {
        $dir = $file.ParentNode.ParentNode
        $name = $file.GetAttribute('Name')
        while ($dir -and $dir.GetAttribute('Id') -ne 'INSTALL_ROOT') {
            $name = Join-Path $dir.GetAttribute('Name') $name
            $dir = $dir.ParentNode
        }
        if (!$dir -or !$pending.ContainsKey($name)) { throw "Unexpected MSI file: $name" }
        $source = $file.GetAttribute('Source')
        if ((Get-FileHash -LiteralPath $source).Hash -ne (Get-FileHash -LiteralPath $pending[$name]).Hash) {
            throw "MSI file differs: $name"
        }
        $pending.Remove($name)
        $target = Join-Path $extracted $name
        [void][IO.Directory]::CreateDirectory((Split-Path $target))
        Move-Item -LiteralPath $source -Destination $target
    }
    if ($pending.Count) { throw "Missing MSI files: $($pending.Keys -join ', ')" }
    $exe = Join-Path $extracted 'IEY.exe'
    if ((Get-Item -LiteralPath $exe).VersionInfo.ProductVersion -ne $ProductVersion) {
        throw 'Incorrect IEY.exe product version'
    }
    Write-Host "Verified $total files in MSI $($product.Version) for IEY $ProductVersion"
    if ($env:GITHUB_ACTIONS -eq 'true') { Test-Launch $exe $Stage }
}

function Test-Launch([string]$Exe, [string]$Stage) {
    # The runner shows its window after Flutter renders. Use only the
    # extracted payload and a fresh account directory on the CI host.
    $start = [Diagnostics.ProcessStartInfo]::new($Exe)
    $start.UseShellExecute = $false
    $start.WorkingDirectory = Split-Path $Exe
    $start.Environment['LOCALAPPDATA'] = Join-Path $Stage 'guest'
    $app = [Diagnostics.Process]::Start($start)
    try {
        $deadline = [DateTime]::UtcNow.AddSeconds(30)
        do {
            Start-Sleep -Milliseconds 200
            $app.Refresh()
            if ($app.HasExited) { throw "IEY exited early: $($app.ExitCode)" }
            if ($app.MainWindowTitle -eq 'IEY') {
                Write-Host 'The extracted MSI rendered its first frame'
                if (!$app.CloseMainWindow() -or !$app.WaitForExit(10000) -or $app.ExitCode) {
                    throw 'IEY did not close normally'
                }
                return
            }
        } while ([DateTime]::UtcNow -lt $deadline)
        throw 'IEY did not show its window'
    } finally {
        if (!$app.HasExited) { $app.Kill(); $app.WaitForExit() }
        $app.Dispose()
    }
}

Set-Location (Join-Path $root 'flutter')
[void][IO.Directory]::CreateDirectory($dist)
$build = [int]$env:IEY_INSTALLER_BUILD
if (!$env:IEY_BUILD_NUMBER) {
    foreach ($version in (Get-PreviousVersions)) {
        $build = [Math]::Max($build, ([version]$version).Build + 1)
    }
}
if ($build -lt 1 -or $build -gt 65535) { throw "MSI build number out of range: $build" }
$env:IEY_INSTALLER_BUILD = $build
$buildName = $ProductVersion.Split('-')[0]
& ./windows/prepare.ps1
flutter.bat build windows --no-pub --release "--build-name=$buildName" "--build-number=$build" "--dart-define=IEY_PRODUCT_VERSION=$ProductVersion"
if ($LASTEXITCODE) { throw 'Flutter Windows build failed' }

$stage = Join-Path $dist ('.trial.' + [IO.Path]::GetRandomFileName())
$bundle = Join-Path $stage 'bundle'
try {
    $release = 'build/windows/x64/runner/Release'
    [void][IO.Directory]::CreateDirectory((Join-Path $bundle 'data'))
    # Flutter refreshes flutter_assets on each build. The rest of Release may
    # still contain debug files and old plugins from previous compilations.
    foreach ($name in @('IEY.exe', 'flutter_windows.dll', 'iey_flutter.dll',
            'file_selector_windows_plugin.dll', 'msvcp140.dll', 'vcruntime140.dll',
            'vcruntime140_1.dll', 'data/app.so', 'data/icudtl.dat')) {
        $source = Join-Path $release $name
        if (!(Get-Item -LiteralPath $source).Length) { throw "Empty file: $name" }
        Copy-Item -LiteralPath $source -Destination (Join-Path $bundle $name)
    }
    Copy-Item -LiteralPath "$release/data/flutter_assets" -Recurse -Destination "$bundle/data"
    $env:IEY_WINDOWS_BUNDLE = $bundle
    cpack --config windows/Installer.cmake -B $stage -G WIX
    if ($LASTEXITCODE) {
        Get-ChildItem -LiteralPath $stage -Recurse -Filter wix.log |
            ForEach-Object { Get-Content -LiteralPath $_.FullName -Tail 30 }
        throw 'CPack Windows packaging failed'
    }
    $msi = Join-Path $stage "IEY-$ProductVersion-Windows-x64.msi"
    Test-Installer $msi $bundle $stage
    Move-Item -LiteralPath $msi -Destination $dist -PassThru | Select-Object -ExpandProperty FullName
} finally {
    Remove-Item -LiteralPath $stage -Recurse -Force
}
