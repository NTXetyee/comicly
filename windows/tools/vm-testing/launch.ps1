param([string]$Data = "manual1", [switch]$Demo)
$base = if ($env:COMICLY_TEST_DATA) { $env:COMICLY_TEST_DATA } else { Join-Path $env:LOCALAPPDATA "comicly-test-data" }
Get-Process Comicly -ErrorAction SilentlyContinue | ForEach-Object { $_.CloseMainWindow() | Out-Null }
Start-Sleep 2
Get-Process Comicly -ErrorAction SilentlyContinue | Stop-Process -Force
$env:COMICLY_DATA_DIR = Join-Path $base $Data
if ($Demo) { $env:COMICLY_DEMO_SOURCES = "1" } else { Remove-Item Env:COMICLY_DEMO_SOURCES -ErrorAction SilentlyContinue }
Start-Process "C:\comicly-test\Comicly.exe"
Add-Type 'using System.Runtime.InteropServices; public static class G { [DllImport("user32.dll")] public static extern bool SetProcessDPIAware(); [DllImport("user32.dll")] public static extern bool MoveWindow(System.IntPtr h, int x, int y, int w, int hh, bool r);}'
[G]::SetProcessDPIAware() | Out-Null
for ($i = 0; $i -lt 20; $i++) { Start-Sleep -Milliseconds 500; $p = Get-Process Comicly -ErrorAction SilentlyContinue | Where-Object { $_.MainWindowHandle -ne 0 } | Select-Object -First 1; if ($p) { break } }
Start-Sleep 1
[G]::MoveWindow($p.MainWindowHandle, 0, 0, 1368, 1030, $true) | Out-Null
"started $($p.Id)"
