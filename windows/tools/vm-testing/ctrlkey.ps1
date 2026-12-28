param([int]$Vk, [int]$Times = 1)
Add-Type @"
using System; using System.Runtime.InteropServices;
public static class K {
  [DllImport("user32.dll")] public static extern void keybd_event(byte vk, byte sc, uint f, UIntPtr e);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
}
"@
$hw = (Get-Process Comicly | Select-Object -First 1).MainWindowHandle
[K]::SetForegroundWindow($hw) | Out-Null
Start-Sleep -Milliseconds 200
for ($i = 0; $i -lt $Times; $i++) {
  [K]::keybd_event(0x11, 0, 0, [UIntPtr]::Zero)
  [K]::keybd_event([byte]$Vk, 0, 0, [UIntPtr]::Zero)
  [K]::keybd_event([byte]$Vk, 0, 2, [UIntPtr]::Zero)
  [K]::keybd_event(0x11, 0, 2, [UIntPtr]::Zero)
  Start-Sleep -Milliseconds 300
}
