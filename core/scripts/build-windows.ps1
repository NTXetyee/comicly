# Builds the core for Windows x64 + ARM64 and generates C# bindings with uniffi-bindgen-cs.
# Output: windows/Core/runtimes/win-<arch>/native/comicly_core.dll and windows/Core/Generated/comicly_core.cs
$ErrorActionPreference = 'Stop'
$Root = Resolve-Path "$PSScriptRoot/../.."
$Core = Join-Path $Root 'core'
$Out = Join-Path $Root 'windows/Core'
$Profile = if ($env:PROFILE) { $env:PROFILE } else { 'release' }
$Flag = if ($Profile -eq 'release') { '--release' } else { '' }
# Pinned to uniffi 0.32.2 (see core/Cargo.toml).
if (-not (Get-Command uniffi-bindgen-cs -ErrorAction SilentlyContinue)) {
  cargo install --locked uniffi-bindgen-cs --git https://github.com/NordSecurity/uniffi-bindgen-cs --tag v0.12.1+v0.32.2
}
# Google's sign-in needs this (google_drive.rs). CI has it as a secret; here it's in the file Google gave, outside the repo.
$google = Join-Path $HOME '.comicly/google-client.json'
if (-not $env:COMICLY_GOOGLE_CLIENT_SECRET -and (Test-Path $google)) {
  $env:COMICLY_GOOGLE_CLIENT_SECRET = (Get-Content $google -Raw | ConvertFrom-Json).installed.client_secret
}
if (-not $env:COMICLY_GOOGLE_CLIENT_SECRET) { Write-Warning 'No Google client secret: this build won''t offer Google Drive.' }
# First, so it also happens when a build below fails. Small ones stay: the next test run is fast then.
& "$PSScriptRoot/clean-stale.ps1" -OverGB 5
Push-Location $Core
foreach ($pair in @(@('x86_64-pc-windows-msvc','win-x64'), @('aarch64-pc-windows-msvc','win-arm64'))) {
  rustup target add $pair[0] | Out-Null
  cargo build -p comicly-core $Flag --target $pair[0]
  if ($LASTEXITCODE -ne 0) { throw "cargo build failed for $($pair[0])" }
  $dst = Join-Path $Out "runtimes/$($pair[1])/native"
  New-Item -ItemType Directory -Force $dst | Out-Null
  Copy-Item "target/$($pair[0])/$Profile/comicly_core.dll" $dst -Force
}
$gen = Join-Path $Out 'Generated'
New-Item -ItemType Directory -Force $gen | Out-Null
uniffi-bindgen-cs --library "target/x86_64-pc-windows-msvc/$Profile/comicly_core.dll" --out-dir $gen
if ($LASTEXITCODE -ne 0) { throw 'uniffi-bindgen-cs failed' }
Pop-Location
Write-Host "Done: $Out"
