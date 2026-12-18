Add-Type @"
using System; using System.Runtime.InteropServices;
public struct RECT { public int L, T, R, B; }
public static class W2 {
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out RECT r);
  [DllImport("user32.dll")] public static extern bool SetProcessDpiAwarenessContext(IntPtr c);
}
"@
[W2]::SetProcessDpiAwarenessContext([IntPtr](-4)) | Out-Null
$hw = (Get-Process Comicly | Select-Object -First 1).MainWindowHandle
$r = New-Object RECT; [W2]::GetWindowRect($hw, [ref]$r) | Out-Null
"$($r.L),$($r.T) - $($r.R),$($r.B)"
Add-Type -AssemblyName System.Windows.Forms
[System.Windows.Forms.Screen]::PrimaryScreen | Select-Object Bounds, WorkingArea | Format-List
