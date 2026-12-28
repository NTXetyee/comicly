param([Parameter(Mandatory)][string]$Out, [string]$Process = "Comicly")
# Saves a picture of the app's window as it is on screen (what it draws on the GPU too).
Add-Type -AssemblyName System.Drawing
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class Shot {
  public struct R { public int L, T, Right, B; }
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("dwmapi.dll")] public static extern int DwmGetWindowAttribute(IntPtr h, int a, out R r, int size);
}
'@
[void][Shot]::SetProcessDPIAware()
$p = Get-Process $Process -ErrorAction Stop | Where-Object { $_.MainWindowHandle -ne 0 } | Sort-Object StartTime | Select-Object -Last 1
[void][Shot]::SetForegroundWindow($p.MainWindowHandle); Start-Sleep -Milliseconds 400
$r = New-Object Shot+R; [void][Shot]::DwmGetWindowAttribute($p.MainWindowHandle, 9, [ref]$r, 16)
$b = New-Object Drawing.Bitmap ($r.Right - $r.L), ($r.B - $r.T)
$g = [Drawing.Graphics]::FromImage($b); $g.CopyFromScreen($r.L, $r.T, 0, 0, $b.Size); $b.Save($Out); $g.Dispose(); $b.Dispose()
"$Out $($r.Right - $r.L)x$($r.B - $r.T)"
