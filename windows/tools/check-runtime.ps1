# Fails when a file in a published build needs the Visual C++ runtime and the build doesn't bring it along.
# Such a build starts on a developer's PC and on CI, which both have the runtime, but not on a PC without it.
param([Parameter(Mandatory)][string]$Path)
$ErrorActionPreference = 'Stop'
$files = @(Get-ChildItem $Path -Recurse -File -Include *.dll, *.exe)
if (-not ($files | Where-Object Name -eq 'comicly_core.dll')) { throw "No Comicly build in $Path" }
$have = @{}; foreach ($f in $files) { $have[$f.Name.ToLowerInvariant()] = $true }
$latin1 = [Text.Encoding]::GetEncoding(28591)
# CultureInvariant: on a Turkish Windows, I and i are different letters and VCRUNTIME140.dll would be missed.
$pattern = [regex]::new('(vcruntime|msvcp|concrt|vcomp|vccorlib)\d+[a-z0-9_]*\.dll(?=\0)', 'IgnoreCase, CultureInvariant')
$missing = foreach ($f in $files) {
  # A native file lists the libraries it loads as plain text in its import table.
  $text = $latin1.GetString([IO.File]::ReadAllBytes($f.FullName))
  $needs = $pattern.Matches($text) |
    ForEach-Object { $_.Value.ToLowerInvariant() } | Sort-Object -Unique | Where-Object { -not $have[$_] }
  if ($needs) { "$($f.Name) needs $($needs -join ', ')" }
}
if ($missing) { throw "The Visual C++ runtime is missing from the build:`n$($missing -join "`n")" }
"$($files.Count) files checked: none needs the Visual C++ runtime."
