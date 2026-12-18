# Closes Comicly normally, clears C:\comicly-test and publishes the current build there.
Get-Process Comicly -ErrorAction SilentlyContinue | ForEach-Object { $_.CloseMainWindow() | Out-Null }
Start-Sleep 3
Get-Process Comicly -ErrorAction SilentlyContinue | Stop-Process -Force
New-Item -ItemType Directory -Force C:\comicly-test | Out-Null
Get-ChildItem C:\comicly-test -Force | Remove-Item -Recurse -Force
Set-Location (Resolve-Path "$PSScriptRoot\..\..\..")
$out = dotnet publish windows/Comicly/Comicly.csproj -c Release -r win-x64 -p:Platform=x64 -o C:\comicly-test 2>&1
$out | Select-String " error " | Select-Object -First 5
"files: " + (Get-ChildItem C:\comicly-test).Count
