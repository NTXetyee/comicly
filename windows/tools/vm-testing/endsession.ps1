# Test helper: sends Comicly what Windows sends at shutdown, then ends it the way Windows does.
Add-Type 'using System; using System.Runtime.InteropServices; public static class W { [DllImport("user32.dll")] public static extern IntPtr SendMessage(IntPtr h, uint m, IntPtr w, IntPtr l); }'
$p = Get-Process Comicly -ErrorAction Stop
[W]::SendMessage($p.MainWindowHandle, 0x0011, [IntPtr]::Zero, [IntPtr]::Zero) | Out-Null
[W]::SendMessage($p.MainWindowHandle, 0x0016, [IntPtr]1, [IntPtr]::Zero) | Out-Null
Stop-Process -Id $p.Id -Force
"ended $($p.Id)"
