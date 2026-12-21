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
    if ($env:GITHUB_ACTIONS -eq 'true') {
        & ./windows/test-package.ps1 -Exe $exe -Guest (Join-Path $Stage 'guest')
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
& ./windows/prepare.ps1 -EnforceLockfile
flutter.bat build windows --no-pub --release "--build-name=$buildName" "--build-number=$build" "--dart-define=IEY_PRODUCT_VERSION=$ProductVersion"
if ($LASTEXITCODE) { throw 'Flutter Windows build failed' }

$stage = Join-Path $dist ('.trial.' + [IO.Path]::GetRandomFileName())
$bundle = Join-Path $stage 'bundle'
try {
    $buildDir = (Resolve-Path 'build/windows/x64').Path
    $release = (Resolve-Path -LiteralPath "$buildDir/runner/Release").Path
    [void][IO.Directory]::CreateDirectory((Join-Path $bundle 'data'))
    # CMake installs engine, plugin, CRT and native asset DLLs next to IEY.exe.
    # Only copy this installation's files. Release can contain removed plugins.
    $libraries = foreach ($file in Get-Content -LiteralPath "$buildDir/install_manifest.txt") {
        if ([IO.Path]::GetExtension($file) -ne '.dll') { continue }
        $path = [IO.Path]::GetFullPath($file)
        if ([IO.Path]::GetDirectoryName($path) -eq $release) {
            [IO.Path]::GetFileName($path)
        }
    }
    foreach ($required in 'flutter_windows.dll', 'iey_flutter.dll') {
        if ($required -notin $libraries) { throw "CMake did not install $required" }
    }
    foreach ($name in @('IEY.exe', 'data/app.so', 'data/icudtl.dat') + $libraries) {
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
