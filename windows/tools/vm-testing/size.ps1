param([int]$W = 600, [int]$H = 900, [int]$X = 0, [int]$Y = 0)
Add-Type @"
using System; using System.Runtime.InteropServices;
public static class Win {
  [DllImport("user32.dll")] public static extern bool MoveWindow(IntPtr h, int x, int y, int w, int hh, bool r);
  [DllImport("user32.dll")] public static extern uint GetDpiForWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr c);
}
"@
[Win]::SetProcessDpiAwarenessContext([IntPtr](-4)) | Out-Null
$p = Get-Process Comicly | Select-Object -First 1
$hw = $p.MainWindowHandle
[Win]::ShowWindow($hw, 9) | Out-Null
$s = [Win]::GetDpiForWindow($hw) / 96.0
[Win]::MoveWindow($hw, [int]($X*$s), [int]($Y*$s), [int]($W*$s), [int]($H*$s), $true) | Out-Null
"scale $s"
