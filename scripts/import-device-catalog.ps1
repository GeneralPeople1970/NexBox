param([Parameter(Mandatory = $true)][string]$Source)
$ErrorActionPreference = 'Stop'
$sourcePath = (Resolve-Path -LiteralPath $Source).Path
$workspacePath = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$assetPath = [IO.Path]::GetFullPath((Join-Path $workspacePath 'Bcore/src/main/assets/device-catalog'))
if (-not $assetPath.StartsWith($workspacePath + [IO.Path]::DirectorySeparatorChar)) { throw 'Invalid asset directory' }
$catalog = @(Get-Content -LiteralPath $sourcePath -Raw -Encoding UTF8 | ConvertFrom-Json)
if ($catalog.Count -eq 0) { throw 'Device catalogue is empty' }
foreach ($entry in $catalog) {
    foreach ($field in @('brand', 'manufacturer', 'device', 'modelName', 'formFactor', 'abis', 'sdkVersions')) {
        if ($null -eq $entry.$field) { throw "Missing catalogue field: $field" }
    }
}
New-Item -ItemType Directory -Path $assetPath -Force | Out-Null
# Mechanical data import only; no Android build or test is invoked.
$utf8 = [Text.UTF8Encoding]::new($false)
[IO.File]::WriteAllText((Join-Path $assetPath 'android-devices-catalog.json'), (ConvertTo-Json -InputObject $catalog -Depth 12 -Compress), $utf8)
$metadata = [ordered]@{
    source = [IO.Path]::GetFileName($sourcePath)
    sourceSha256 = (Get-FileHash -LiteralPath $sourcePath -Algorithm SHA256).Hash.ToLowerInvariant()
    records = $catalog.Count
    phones = @($catalog | Where-Object formFactor -eq 'Phone').Count
    provenance = 'User-provided local catalogue; source licence and firmware accuracy not independently verified.'
}
[IO.File]::WriteAllText((Join-Path $assetPath 'source.json'), ($metadata | ConvertTo-Json), $utf8)
$metadata | ConvertTo-Json
