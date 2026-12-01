param(
    [Parameter(Mandatory = $false)]
    [string]$ApkDirectory = (Join-Path (Split-Path $PSScriptRoot -Parent | Split-Path -Parent) 're-artifacts\apks')
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$profileRoot = Join-Path $repoRoot 'hook-xiaomi\src\main\resources\snapperx\profiles'
$sdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { 'C:\Android' }
$apkAnalyzer = Join-Path $sdkRoot 'cmdline-tools\latest\bin\apkanalyzer.bat'

if (-not (Test-Path -LiteralPath $ApkDirectory -PathType Container)) {
    throw "APK directory not found: $ApkDirectory"
}
if (-not (Test-Path -LiteralPath $apkAnalyzer -PathType Leaf)) {
    throw "apkanalyzer not found: $apkAnalyzer"
}
if (-not $env:JAVA_HOME) {
    throw 'JAVA_HOME must point to Java 17 before running this validator.'
}

function Read-Properties([string]$Path) {
    $map = @{}
    foreach ($line in Get-Content -LiteralPath $Path) {
        $trimmed = $line.Trim()
        if (-not $trimmed -or $trimmed.StartsWith('#')) { continue }
        $index = $trimmed.IndexOf('=')
        if ($index -le 0) { continue }
        $map[$trimmed.Substring(0, $index).Trim()] = $trimmed.Substring($index + 1).Trim()
    }
    return $map
}

function Assert-DexMethod([string[]]$Tree, [hashtable]$Profile, [string]$Prefix) {
    $class = $Profile["$Prefix.class"]
    if (-not $class) { return }
    $method = $Profile["$Prefix.method"]
    $returnType = $Profile["$Prefix.return"]
    $params = $Profile["$Prefix.params"]
    $needle = "$class $returnType $method($params)"
    if (-not ($Tree | Select-String -SimpleMatch $needle -Quiet)) {
        throw "Missing DEX method for $Prefix`: $needle"
    }
}

function Assert-DexConstructor([string[]]$Tree, [hashtable]$Profile) {
    $class = $Profile['controller.class']
    $params = $Profile['controller.params']
    $needle = "$class <init>($params)"
    if (-not ($Tree | Select-String -SimpleMatch $needle -Quiet)) {
        throw "Missing controller constructor: $needle"
    }
}

function Assert-Resources([string]$Apk, [hashtable]$Profile) {
    $required = @($Profile['fingerprint.resources'] -split ',' | ForEach-Object { $_.Trim() } | Where-Object { $_ })
    if ($required.Count -eq 0) { return }
    $names = @(& $apkAnalyzer resources names --type id --config default --package com.miui.screenshot $Apk)
    foreach ($name in $required) {
        if ($names -notcontains $name) {
            throw "Missing required resource id: $name"
        }
    }
}

$profilesByVersion = @{}
Get-ChildItem -LiteralPath $profileRoot -Filter '*.properties' | ForEach-Object {
    $profile = Read-Properties $_.FullName
    $profilesByVersion[$profile['screenshot.versionCode']] = @{ Path = $_.FullName; Values = $profile }
}

$verified = 0
Get-ChildItem -LiteralPath $ApkDirectory -Filter '*.apk' | ForEach-Object {
    $apk = $_.FullName
    $version = (& $apkAnalyzer manifest version-code $apk | Select-Object -Last 1).Trim()
    if (-not $profilesByVersion.ContainsKey($version)) {
        Write-Host "REFERENCE vc=$version $($_.Name)"
    } else {
        $entry = $profilesByVersion[$version]
        $profile = $entry.Values
        $tree = & $apkAnalyzer dex packages $apk
        Assert-DexMethod $tree $profile 'crop'
        Assert-DexMethod $tree $profile 'selection'
        Assert-DexMethod $tree $profile 'screenshot.dispatcher'
        Assert-DexMethod $tree $profile 'actionbar'
        Assert-DexMethod $tree $profile 'controller.dismiss'
        Assert-DexMethod $tree $profile 'ui.ready'
        Assert-DexMethod $tree $profile 'ui.crop'
        Assert-DexMethod $tree $profile 'callback.dismiss'
        Assert-DexMethod $tree $profile 'callback.screenshot'
        Assert-DexConstructor $tree $profile
        Assert-Resources $apk $profile
        $verified++
        Write-Host "VERIFIED vc=$version profile=$($profile['profile.id']) $($_.Name)"
    }
}

if ($verified -eq 0) {
    throw 'No target APK matched a checked-in profile.'
}
Write-Host "Profile verification complete: $verified target APK(s)."
