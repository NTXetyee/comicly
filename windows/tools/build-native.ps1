# Builds the long strip's renderer (windows/StripRenderer) and puts it next to the core's library, from where every
# project copies it: windows/Core/runtimes/win-<arch>/native/comicly_strip.dll
param([string[]]$Arch = @('x64', 'arm64'))
$ErrorActionPreference = 'Stop'
$crate = Resolve-Path "$PSScriptRoot/../StripRenderer"
$targets = @{ x64 = 'x86_64-pc-windows-msvc'; arm64 = 'aarch64-pc-windows-msvc' }
Push-Location $crate
try {
  foreach ($a in $Arch) {
    cargo build --release --locked --target $targets[$a]
    if ($LASTEXITCODE -ne 0) { throw "cargo build failed for $a" }
    $out = "$PSScriptRoot/../Core/runtimes/win-$a/native"
    New-Item -ItemType Directory -Force $out | Out-Null
    Copy-Item "target/$($targets[$a])/release/comicly_strip.dll" $out -Force
  }
}
finally { Pop-Location }
