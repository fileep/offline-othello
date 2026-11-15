# Builds engine.wasm: the app's real engine source, compiled with the NDK's clang to WebAssembly, so the
# JVM tests can run the actual Edax code on a computer through bridge.mjs and Node.
# -Toolchain names another checkout's .toolchain folder, for a copy of the project that has none.
param([string]$Toolchain = '')
$ErrorActionPreference = 'Stop'
$here = $PSScriptRoot
$root = Split-Path (Split-Path $here)
if (-not $Toolchain) { $Toolchain = "$root\.toolchain" }
$bin = "$Toolchain\android-sdk\ndk\29.0.14206865\toolchains\llvm\prebuilt\windows-x86_64\bin"
$cpp = "$root\app\src\main\cpp"

& "$bin\clang.exe" --target=wasm32 -nostdlibinc -I "$here\fakeinc" -I "$cpp" -O2 -ffast-math `
    -D__unix__ -DNDEBUG -D_GNU_SOURCE=1 -DUNICODE -w -c "$here\harness.c" -o "$here\harness.o"
if ($LASTEXITCODE -ne 0) { throw "compile failed" }
& "$bin\wasm-ld.exe" "$here\harness.o" -o "$here\engine.wasm" --no-entry --allow-undefined `
    --initial-memory=268435456 --max-memory=2147483648 -z stack-size=8388608 --gc-sections
if ($LASTEXITCODE -ne 0) { throw "link failed" }
Remove-Item "$here\harness.o"
Write-Output "built $here\engine.wasm"
