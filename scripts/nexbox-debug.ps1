# Examples:
#   .\scripts\nexbox-debug.ps1 users list
#   .\scripts\nexbox-debug.ps1 apps host-list
#   .\scripts\nexbox-debug.ps1 apps clone-list -UserId 1
#   .\scripts\nexbox-debug.ps1 apps stop -UserId 1 -CreateTime 123456 -PackageName com.example.app
#   .\scripts\nexbox-debug.ps1 device save -UserId 1 -JsonPath .\device.json
#   .\scripts\nexbox-debug.ps1 logs enable
#   .\scripts\nexbox-debug.ps1 logs list -MinLevel warn -Query "GMS" -Limit 200
#   .\scripts\nexbox-debug.ps1 logs export -OutputPath .\nexbox-logs.txt
#   .\scripts\nexbox-debug.ps1 users prune-all-empty -ConfirmAll
#   .\scripts\nexbox-debug.ps1 apps clone-check -FromHost $true -PackageName com.example.app
#   .\scripts\nexbox-debug.ps1 gallery list -Type image
#   .\scripts\nexbox-debug.ps1 sim get -UserId 1
[CmdletBinding()]
param(
    [Parameter(Mandatory = $true, Position = 0)]
    [string] $Command,
    [Parameter(Position = 1)]
    [string] $Action,
    [string] $Serial,
    [string] $AdbPath,
    [string] $ApplicationId = "com.nexbox.app",
    [int] $UserId = -1,
    [long] $CreateTime = -1,
    [string] $Name,
    [string] $PackageName,
    [string] $ModulePackage,
    [string] $TargetPackage,
    [string] $TargetActivity,
    [string] $Path,
    [string[]] $Paths,
    [string] $Json,
    [Alias("ConfigPath")]
    [string] $JsonPath,
    [double] $Latitude,
    [double] $Longitude,
    [string[]] $Packages,
    [string[]] $Targets,
    [long] $MediaId = -1,
    [long[]] $MediaIds,
    [switch] $ConfirmAll,
    [switch] $ConfirmDeletion,
    [switch] $ConfirmLogcatClear,
    [Nullable[bool]] $FromHost,
    [Nullable[bool]] $ShowSystem,
    [Nullable[bool]] $ShowPackageName,
    [Nullable[bool]] $Reverse,
    [ValidateSet("name", "package", "package_name", "size", "apk_size", "first_install", "first_install_time", "last_update", "last_update_time")]
    [string] $Sort,
    [ValidateSet("all", "image", "video")]
    [string] $Type,
    [ValidateSet("all", "ids", "model", "sim")]
    [string] $Part,
    [Nullable[bool]] $Enabled,
    [Nullable[bool]] $Launch,
    [Nullable[bool]] $LaunchChooser,
    [switch] $NewUser,
    [Nullable[bool]] $HideRoot,
    [Nullable[bool]] $AutoFreeze,
    [Nullable[bool]] $InstantFreezeButton,
    [Nullable[bool]] $FreezeExcluded,
    [Nullable[bool]] $RecordingEnabled,
    [Nullable[bool]] $AdbEnabled,
    [Alias("CliEnabled")]
    [Nullable[bool]] $DebugEnabled,
    [ValidateSet("all", "verbose", "debug", "info", "warn", "error")]
    [string] $MinLevel,
    [ValidateSet("all", "verbose", "debug", "info", "warn", "error")]
    [string] $Level,
    [string] $Query,
    [string] $Tag,
    [Alias("Process")]
    [string] $ProcessName,
    [Alias("Thread")]
    [string] $ThreadName,
    [Alias("Session")]
    [string] $SessionId,
    [Alias("LogContext")]
    [string] $LogContext,
    [long] $SinceMillis = -1,
    [long] $UntilMillis = -1,
    [int] $Limit = -1,
    [Nullable[bool]] $NewestFirst,
    [Nullable[bool]] $StopAtLimit,
    [Nullable[bool]] $Diagnostics,
    [Alias("ExportPath")]
    [string] $OutputPath,
    [ValidateSet("carto", "osm", "custom")]
    [string] $Provider,
    [string] $Template,
    [string] $Attribution
)

$ErrorActionPreference = "Stop"

function Fail([string] $Message) {
    $errorObject = [ordered]@{
        schema = 1
        ok = $false
        command = $Command
        error = [ordered]@{ code = "cli_error"; message = $Message }
    }
    [Console]::Out.WriteLine(($errorObject | ConvertTo-Json -Compress -Depth 20))
    exit 1
}

function Find-Adb {
    if ($AdbPath) { return (Resolve-Path -LiteralPath $AdbPath).Path }
    $candidates = @()
    if ($env:ANDROID_HOME) { $candidates += (Join-Path $env:ANDROID_HOME "platform-tools\adb.exe") }
    if ($env:ANDROID_SDK_ROOT) { $candidates += (Join-Path $env:ANDROID_SDK_ROOT "platform-tools\adb.exe") }
    $candidates += "D:\Android\Sdk\platform-tools\adb.exe"
    foreach ($candidate in $candidates) {
        if (Test-Path -LiteralPath $candidate -PathType Leaf) { return (Resolve-Path -LiteralPath $candidate).Path }
    }
    $fromPath = Get-Command adb.exe -ErrorAction SilentlyContinue
    if ($fromPath) { return $fromPath.Source }
    throw "adb.exe was not found; pass -AdbPath or configure ANDROID_HOME"
}

function Invoke-Adb([string[]] $Arguments) {
    $output = & $adb @Arguments 2>&1
    $exitCode = $LASTEXITCODE
    if ($exitCode -ne 0) { throw "adb exited ${exitCode}: $($output -join [Environment]::NewLine)" }
    return @($output)
}

function Select-Device {
    if ($Serial) { return $Serial }
    $lines = Invoke-Adb @("devices")
    $devices = @($lines | ForEach-Object {
        if ($_ -match '^([^\s]+)\s+device\s*$') { $Matches[1] }
    })
    if ($devices.Count -eq 0) { throw "No authorized adb device is connected" }
    if ($devices.Count -gt 1) { throw "Multiple adb devices are connected; pass -Serial ($($devices -join ', '))" }
    return $devices[0]
}

function Put-IfPresent([hashtable] $Object, [string] $Key, $Value) {
    if ($null -ne $Value) { $Object[$Key] = $Value }
}

function Read-JsonObject([string] $Text) {
    if (-not $Text) { return $null }
    $parsed = $Text | ConvertFrom-Json
    if ($parsed -isnot [pscustomobject]) { throw "JSON request must be an object" }
    return $parsed
}

function Copy-JsonProperties([hashtable] $Target, $Source) {
    if ($null -eq $Source) { return }
    foreach ($property in $Source.PSObject.Properties) { $Target[$property.Name] = $property.Value }
}

try {
    if ($Action) {
        if ($Command.Contains(".")) { throw "Use either a dotted command or separate category/action" }
        $Command = "$Command.$Action"
    } elseif ($Command -ne "help" -and -not $Command.Contains(".")) {
        throw "Pass a command such as 'users list' or 'users.list'"
    }
    $adb = Find-Adb
    $device = Select-Device
    if ($Command -eq "logs.logcat") {
        $priority = switch ($MinLevel) {
            "debug" { "D" }
            "info" { "I" }
            "warn" { "W" }
            "error" { "E" }
            default { "V" }
        }
        $lineLimit = if ($Limit -gt 0) { $Limit } else { 300 }
        if ($lineLimit -gt 3000) { throw "Limit must be between 1 and 3000" }
        $logLines = @(Invoke-Adb @("-s", $device, "logcat", "-d", "-v", "threadtime", "-t", "$lineLimit", "NexBox:$priority", "*:S"))
        $terms = if ($Query) { $Query.Trim().Split([char[]]@(' ', "`t", "`r", "`n"), [System.StringSplitOptions]::RemoveEmptyEntries) } else { @() }
        if ($terms.Count -gt 0) {
            $logLines = @($logLines | Where-Object {
                $line = $_
                @($terms | Where-Object { $line -notmatch [regex]::Escape($_) }).Count -eq 0
            })
        }
        $envelope = [ordered]@{
            schema = 1
            ok = $true
            command = $Command
            data = [ordered]@{
                source = "logcat"
                device = $device
                tag = "NexBox"
                minLevel = if ($MinLevel) { $MinLevel } else { "verbose" }
                returnedCount = $logLines.Count
                lines = @($logLines)
            }
        }
        [Console]::Out.WriteLine(($envelope | ConvertTo-Json -Compress -Depth 10))
        exit 0
    }
    if ($Command -eq "logs.clear-logcat") {
        if (-not $ConfirmLogcatClear.IsPresent) { throw "Pass -ConfirmLogcatClear to clear the device Logcat buffer" }
        Invoke-Adb @("-s", $device, "logcat", "-c") | Out-Null
        $envelope = [ordered]@{
            schema = 1
            ok = $true
            command = $Command
            data = [ordered]@{ source = "logcat"; cleared = $true; device = $device }
        }
        [Console]::Out.WriteLine(($envelope | ConvertTo-Json -Compress -Depth 10))
        exit 0
    }
    $request = @{}
    Put-IfPresent $request "userId" $(if ($UserId -ge 0) { $UserId } else { $null })
    Put-IfPresent $request "createTime" $(if ($CreateTime -ge 0) { $CreateTime } else { $null })
    Put-IfPresent $request "name" $Name
    Put-IfPresent $request "packageName" $PackageName
    Put-IfPresent $request "modulePackage" $ModulePackage
    Put-IfPresent $request "targetPackage" $TargetPackage
    Put-IfPresent $request "targetActivity" $TargetActivity
    Put-IfPresent $request "path" $Path
    if ($Paths) { $request["paths"] = @($Paths | ForEach-Object { $_ -split ',' } | Where-Object { $_.Trim() } | ForEach-Object { $_.Trim() }) }
    Put-IfPresent $request "latitude" $(if ($PSBoundParameters.ContainsKey("Latitude")) { $Latitude } else { $null })
    Put-IfPresent $request "longitude" $(if ($PSBoundParameters.ContainsKey("Longitude")) { $Longitude } else { $null })
    Put-IfPresent $request "packages" $Packages
    Put-IfPresent $request "targets" $Targets
    Put-IfPresent $request "mediaId" $(if ($MediaId -gt 0) { $MediaId } else { $null })
    Put-IfPresent $request "mediaIds" $MediaIds
    if ($ConfirmAll.IsPresent) { $request["confirm"] = $true }
    if ($ConfirmDeletion.IsPresent) { $request["confirm"] = $true }
    Put-IfPresent $request "fromHost" $FromHost
    Put-IfPresent $request "showSystem" $ShowSystem
    Put-IfPresent $request "showPackageName" $ShowPackageName
    if ($Command -eq "apps.options-set") {
        if ($null -ne $ShowSystem) { $request["showSystemApps"] = $ShowSystem }
        if ($null -ne $ShowPackageName) { $request["showPackageName"] = $ShowPackageName }
    }
    Put-IfPresent $request "reverse" $Reverse
    Put-IfPresent $request "sort" $Sort
    Put-IfPresent $request "type" $Type
    Put-IfPresent $request "part" $Part
    Put-IfPresent $request "enabled" $Enabled
    Put-IfPresent $request "launch" $Launch
    Put-IfPresent $request "launchChooser" $LaunchChooser
    if ($NewUser.IsPresent) { $request["newUser"] = $true }
    Put-IfPresent $request "hideRoot" $HideRoot
    Put-IfPresent $request "autoFreeze" $AutoFreeze
    Put-IfPresent $request "instantFreezeButton" $InstantFreezeButton
    Put-IfPresent $request "freezeExcluded" $FreezeExcluded
    Put-IfPresent $request "recordingEnabled" $RecordingEnabled
    Put-IfPresent $request "adbEnabled" $AdbEnabled
    Put-IfPresent $request "debugEnabled" $DebugEnabled
    Put-IfPresent $request "minLevel" $MinLevel
    Put-IfPresent $request "level" $Level
    Put-IfPresent $request "query" $Query
    Put-IfPresent $request "tag" $Tag
    Put-IfPresent $request "process" $ProcessName
    Put-IfPresent $request "thread" $ThreadName
    Put-IfPresent $request "session" $SessionId
    Put-IfPresent $request "context" $LogContext
    Put-IfPresent $request "sinceMillis" $(if ($SinceMillis -ge 0) { $SinceMillis } else { $null })
    Put-IfPresent $request "untilMillis" $(if ($UntilMillis -ge 0) { $UntilMillis } else { $null })
    Put-IfPresent $request "limit" $(if ($Limit -gt 0) { $Limit } else { $null })
    Put-IfPresent $request "newestFirst" $NewestFirst
    Put-IfPresent $request "stopAtLimit" $StopAtLimit
    Put-IfPresent $request "diagnostics" $Diagnostics
    Put-IfPresent $request "provider" $Provider
    Put-IfPresent $request "template" $Template
    Put-IfPresent $request "attribution" $Attribution

    if ($JsonPath) {
        if (-not (Test-Path -LiteralPath $JsonPath -PathType Leaf)) { throw "JSON file does not exist: $JsonPath" }
        $jsonObject = Read-JsonObject (Get-Content -LiteralPath $JsonPath -Raw -Encoding UTF8)
        if ($Command -eq "device.save") { $request["profile"] = $jsonObject }
        elseif ($Command -eq "sim.set") { $request["simProfile"] = $jsonObject }
        else { Copy-JsonProperties $request $jsonObject }
    }
    if ($Json) {
        $jsonObject = Read-JsonObject $Json
        if ($Command -eq "device.save") { $request["profile"] = $jsonObject }
        elseif ($Command -eq "sim.set") { $request["simProfile"] = $jsonObject }
        else { Copy-JsonProperties $request $jsonObject }
    }

    $wire = [ordered]@{ command = $Command; request = $request }
    $json = $wire | ConvertTo-Json -Compress -Depth 30
    $bytes = [Text.Encoding]::UTF8.GetBytes($json)
    $temporaryLocal = $null
    $temporaryRemote = $null
    $temporaryRemoteExport = $null
    $authority = "content://$ApplicationId.debug"
    $contentArgs = @("-s", $device, "shell", "content", "call", "--uri", $authority,
        "--method", "execute")
    try {
        if ($bytes.Length -le 49152) {
            $encoded = ([Convert]::ToBase64String($bytes).TrimEnd('=')).Replace('+', '-').Replace('/', '_')
            $contentArgs += @("--arg", ("b64:" + $encoded))
        } else {
            $temporaryLocal = Join-Path ([IO.Path]::GetTempPath()) ("nexbox-debug-" + [Guid]::NewGuid().ToString("N") + ".json")
            [IO.File]::WriteAllBytes($temporaryLocal, $bytes)
            $temporaryRemote = "/sdcard/Android/data/$ApplicationId/files/debug-cli/" + [IO.Path]::GetFileName($temporaryLocal)
            Invoke-Adb @("-s", $device, "shell", "mkdir", "-p", "/sdcard/Android/data/$ApplicationId/files/debug-cli") | Out-Null
            Invoke-Adb @("-s", $device, "push", $temporaryLocal, $temporaryRemote) | Out-Null
            $contentArgs += @("--arg", ("file:" + $temporaryRemote))
        }
        $raw = Invoke-Adb $contentArgs
        $text = ($raw -join [Environment]::NewLine)
        if ($text -match 'json_b64=([^,}\]]+)') {
            $encodedResponse = $Matches[1].Replace('-', '+').Replace('_', '/')
            switch ($encodedResponse.Length % 4) {
                2 { $encodedResponse += '==' }
                3 { $encodedResponse += '=' }
            }
            $responseBytes = [Convert]::FromBase64String($encodedResponse)
            $response = [Text.Encoding]::UTF8.GetString($responseBytes)
        } elseif ($text -match 'json_path=([^,}\]]+)') {
            $temporaryRemoteResult = $Matches[1].Trim('"')
            $temporaryLocalResult = Join-Path ([IO.Path]::GetTempPath()) ("nexbox-debug-result-" + [Guid]::NewGuid().ToString("N") + ".json")
            try {
                Invoke-Adb @("-s", $device, "pull", $temporaryRemoteResult, $temporaryLocalResult) | Out-Null
                $response = Get-Content -LiteralPath $temporaryLocalResult -Raw -Encoding UTF8
            } finally {
                & $adb -s $device shell rm -f $temporaryRemoteResult 2>$null | Out-Null
                if (Test-Path -LiteralPath $temporaryLocalResult) { Remove-Item -LiteralPath $temporaryLocalResult -Force }
            }
        } else { throw "Debug provider returned no JSON response: $text" }
        $decoded = $response | ConvertFrom-Json
        if ($decoded.ok -and $Command -eq "help" -and $decoded.data.commands) {
            $commands = @($decoded.data.commands) + @("logs.logcat", "logs.clear-logcat")
            $decoded.data | Add-Member -NotePropertyName "commands" -NotePropertyValue @($commands | Select-Object -Unique) -Force
            $response = $decoded | ConvertTo-Json -Compress -Depth 30
        }
        if ($decoded.ok -and $Command -eq "logs.export" -and $OutputPath) {
            $remoteExport = $decoded.data.path
            if (-not $remoteExport) { throw "Log export response did not contain a remote path" }
            $temporaryRemoteExport = $remoteExport
            $resolvedOutput = [IO.Path]::GetFullPath($OutputPath)
            if (Test-Path -LiteralPath $resolvedOutput -PathType Container) {
                $resolvedOutput = Join-Path $resolvedOutput $decoded.data.fileName
            }
            $parent = Split-Path -Parent $resolvedOutput
            if ($parent -and -not (Test-Path -LiteralPath $parent)) {
                New-Item -ItemType Directory -Path $parent -Force | Out-Null
            }
            Invoke-Adb @("-s", $device, "pull", $remoteExport, $resolvedOutput) | Out-Null
            Invoke-Adb @("-s", $device, "shell", "rm", "-f", $remoteExport) | Out-Null
            $temporaryRemoteExport = $null
            $decoded.data | Add-Member -NotePropertyName "remotePath" -NotePropertyValue $remoteExport -Force
            $decoded.data | Add-Member -NotePropertyName "path" -NotePropertyValue $resolvedOutput -Force
            $decoded.data | Add-Member -NotePropertyName "remotePathRemoved" -NotePropertyValue $true -Force
            $response = $decoded | ConvertTo-Json -Compress -Depth 30
        }
        [Console]::Out.WriteLine($response.Trim())
        if (-not $decoded.ok) { exit 1 }
    } finally {
        if ($temporaryRemote) { & $adb -s $device shell rm -f $temporaryRemote 2>$null | Out-Null }
        if ($temporaryRemoteExport) { & $adb -s $device shell rm -f $temporaryRemoteExport 2>$null | Out-Null }
        if ($temporaryLocal -and (Test-Path -LiteralPath $temporaryLocal)) { Remove-Item -LiteralPath $temporaryLocal -Force }
    }
} catch {
    Fail $_.Exception.Message
}
