param([int]$X = 700, [int]$Y = 500, [int]$Notches = 1, [switch]$NoCtrl)
# Turns the mouse wheel at screen pixel X,Y (positive = up/away), holding Ctrl unless -NoCtrl, through real input events.
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class MW {
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte scan, uint flags, UIntPtr extra);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, int dx, int dy, int data, UIntPtr extra);
}
'@
[MW]::SetProcessDPIAware() | Out-Null
[MW]::SetCursorPos($X, $Y) | Out-Null
Start-Sleep -Milliseconds 150
if (-not $NoCtrl) { [MW]::keybd_event(0x11, 0, 0, [UIntPtr]::Zero); Start-Sleep -Milliseconds 80 }
$step = if ($Notches -ge 0) { 120 } else { -120 }
for ($i = 0; $i -lt [Math]::Abs($Notches); $i++) { [MW]::mouse_event(0x0800, 0, 0, $step, [UIntPtr]::Zero); Start-Sleep -Milliseconds 120 }
if (-not $NoCtrl) { Start-Sleep -Milliseconds 80; [MW]::keybd_event(0x11, 0, 2, [UIntPtr]::Zero) }
"wheel $Notches at $X,$Y"
