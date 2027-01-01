# Frees the disk from old core builds. Cargo keeps every copy it ever made in target/debug (a new one with each version),
# and never removes one: that came to 48 GB in two weeks. Deletes only this checkout's core/target/debug. The release
# folders stay: Android's unit tests load target/release, and the others make the next build fast.
#   clean-stale.ps1                 deletes target/debug
#   clean-stale.ps1 -OverGB 5       only when it is larger than that (build-windows.ps1 calls it so)
param([double]$OverGB = 0, [double]$WarnGB = 15, [string]$Target = (Join-Path $PSScriptRoot '../target'))
$ErrorActionPreference = 'Stop'
if (-not (Test-Path $Target)) { 'core/target: nothing there'; return }
$Target = (Resolve-Path $Target).Path; $debug = Join-Path $Target 'debug'
function Get-GB([string]$Path) {
  if (-not (Test-Path $Path)) { return 0 }
  # Cargo links some files twice; they count twice here.
  [math]::Round((Get-ChildItem $Path -Recurse -File -Force -ErrorAction SilentlyContinue | Measure-Object Length -Sum).Sum / 1GB, 1)
}
$size = Get-GB $debug
if ((Test-Path $debug) -and $size -ge $OverGB) {
  # Another session may be building, in this checkout or another one: taking its files away would break that build.
  if (Get-Process cargo, rustc -ErrorAction SilentlyContinue) { "core/target/debug: $size GB, left alone because a Rust build is running" }
  else {
    Remove-Item -LiteralPath $debug -Recurse -Force
    "core/target/debug: $size GB deleted"
  }
}
$all = Get-GB $Target
"core/target: $all GB"
if ($all -gt $WarnGB) { Write-Warning "core/target is still $all GB. Old copies in the release folders aren't deleted by themselves; 'cargo clean' in core removes everything." }
