param([int]$X, [int]$Y, [string]$Mod = "ctrl")
# Clicks at screenshot coordinates (1456-wide frame) holding a modifier, through SendInput.
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class M {
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte scan, uint flags, UIntPtr extra);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, int dx, int dy, uint data, UIntPtr extra);
}
'@
[M]::SetProcessDPIAware() | Out-Null
$f = 1920 / 1456
$vk = if ($Mod -eq "shift") { 0x10 } else { 0x11 }
[M]::SetCursorPos([int]($X * $f), [int]($Y * $f)) | Out-Null
Start-Sleep -Milliseconds 150
[M]::keybd_event($vk, 0, 0, [UIntPtr]::Zero)
Start-Sleep -Milliseconds 80
[M]::mouse_event(0x2, 0, 0, 0, [UIntPtr]::Zero)
Start-Sleep -Milliseconds 60
[M]::mouse_event(0x4, 0, 0, 0, [UIntPtr]::Zero)
Start-Sleep -Milliseconds 80
[M]::keybd_event($vk, 0, 2, [UIntPtr]::Zero)
"clicked $Mod at $X,$Y"
