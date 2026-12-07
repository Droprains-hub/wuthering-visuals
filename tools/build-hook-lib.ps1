param(
    [Parameter(Mandatory = $true)]
    [string]$Ndk,
    [string]$Out = ""
)

$ErrorActionPreference = "Stop"
$workspace = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
if (-not $Out) {
    $Out = Join-Path $workspace "app\src\main\assets\hook\arm64-v8a\libwuwa_hook.so"
}
$source = Join-Path $workspace "app\src\main\cpp\wuwa_hook.cpp"
$clang = Join-Path $Ndk "toolchains\llvm\prebuilt\windows-x86_64\bin\aarch64-linux-android26-clang++.cmd"
if (-not (Test-Path -LiteralPath $clang)) {
    throw "NDK clang++ not found: $clang (pass -Ndk <android-ndk-r26d>)"
}
New-Item -ItemType Directory -Force -Path (Split-Path $Out) | Out-Null
& $clang -shared -fPIC -O2 -std=c++17 '-Wl,-z,max-page-size=16384' `
    -o $Out $source -llog -landroid -static-libstdc++
if ($LASTEXITCODE -ne 0) { throw "clang failed with exit code $LASTEXITCODE" }
Get-Item -LiteralPath $Out | Select-Object FullName, Length, LastWriteTime
