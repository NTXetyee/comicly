# Drives the running Comicly with real input, step by step, e.g.
#   drive.ps1 wheel:-120*5 ctrlwheel:120 key:PageDown drag:right,850,600,850,300 click:850,600 double:850,600 middle:850,600 move:850,900 wait:500 id:ReaderSettings shot:C:\x.png
# Positions are pixels in the window. "id:", "name:" and "button:" press a control by its automation id or name; "tap:" clicks in the middle of it. Stops if another window is in front.
param([Parameter(ValueFromRemainingArguments)][string[]]$Steps)
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes, System.Windows.Forms
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class Dr {
  public struct R { public int L, T, Right, B; }
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, int dx, int dy, int data, UIntPtr e);
  [DllImport("user32.dll")] public static extern void keybd_event(byte k, byte s, uint f, UIntPtr e);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int c);
  [DllImport("user32.dll")] public static extern bool MoveWindow(IntPtr h, int x, int y, int w, int hh, bool r);
  [DllImport("dwmapi.dll")] public static extern int DwmGetWindowAttribute(IntPtr h, int a, out R r, int size);
}
'@
[void][Dr]::SetProcessDPIAware()
$p = Get-Process Comicly | Where-Object { $_.MainWindowHandle -ne 0 } | Sort-Object StartTime | Select-Object -Last 1
$h = $p.MainWindowHandle; $z = [UIntPtr]::Zero
function Frame { $r = New-Object Dr+R; [void][Dr]::DwmGetWindowAttribute($h, 9, [ref]$r, 16); $r }
$screen = [Windows.Forms.Screen]::PrimaryScreen.Bounds
# A real mouse move (0x8001: absolute, in 65536ths of the screen); SetCursorPos alone isn't one for a drag.
function To($x, $y) {
  $f = Frame
  [Dr]::mouse_event(0x8001, [int](($f.L + $x + 0.5) * 65536 / $screen.Width), [int](($f.T + $y + 0.5) * 65536 / $screen.Height), 0, $z); Start-Sleep -Milliseconds 40
}
function Key([byte]$k, [bool]$down) { [Dr]::keybd_event($k, 0, $(if ($down) { 0 } else { 2 }), $z) }
[void][Dr]::SetForegroundWindow($h); Start-Sleep -Milliseconds 250
$buttons = @{ left = 2, 4; right = 8, 16; middle = 32, 64 }
foreach ($s in $Steps) {
  $what, $rest = $s -split ':', 2
  if ([Dr]::GetForegroundWindow() -ne $h -and $what -ne 'shot') { "stopped before $s`: another window is in front"; break }
  switch ($what) {
    'wait' { Start-Sleep -Milliseconds ([int]$rest) }
    'move' { $x, $y = $rest -split ','; To $x $y }
    { $_ -in 'wheel', 'ctrlwheel' } {
      $d, $n = $rest -split '\*'; if (-not $n) { $n = 1 }
      if ($what -eq 'ctrlwheel') { Key 0x11 $true }
      for ($i = 0; $i -lt [int]$n; $i++) { [Dr]::mouse_event(0x800, 0, 0, [int]$d, $z); Start-Sleep -Milliseconds 100 }
      if ($what -eq 'ctrlwheel') { Start-Sleep -Milliseconds 100; Key 0x11 $false }
    }
    { $_ -in 'click', 'double', 'right', 'middle' } {
      $x, $y = $rest -split ','; To $x $y; $b = $buttons[$(if ($what -in 'click', 'double') { 'left' } else { $what })]
      foreach ($n in 1..$(if ($what -eq 'double') { 2 } else { 1 })) { [Dr]::mouse_event($b[0], 0, 0, 0, $z); Start-Sleep -Milliseconds 60; [Dr]::mouse_event($b[1], 0, 0, 0, $z); Start-Sleep -Milliseconds 60 }
    }
    'drag' {
      $b, $x1, $y1, $x2, $y2 = $rest -split ','; To $x1 $y1; [Dr]::mouse_event($buttons[$b][0], 0, 0, 0, $z)
      for ($i = 1; $i -le 15; $i++) { To ([int]$x1 + ([int]$x2 - [int]$x1) * $i / 15) ([int]$y1 + ([int]$y2 - [int]$y1) * $i / 15) }
      [Dr]::mouse_event($buttons[$b][1], 0, 0, 0, $z)
    }
    # flick:right,x1,y1,x2,y2,ms: drags there at an even speed and lets go while still moving (drag: comes to rest first).
    'flick' {
      $b, $x1, $y1, $x2, $y2, $ms = $rest -split ','; To $x1 $y1; $f = Frame; [Dr]::mouse_event($buttons[$b][0], 0, 0, 0, $z)
      $clock = [Diagnostics.Stopwatch]::StartNew()
      do {
        Start-Sleep -Milliseconds 1; $at = [Math]::Min(1.0, $clock.Elapsed.TotalMilliseconds / [int]$ms)
        $x = [int]$x1 + ([int]$x2 - [int]$x1) * $at; $y = [int]$y1 + ([int]$y2 - [int]$y1) * $at
        [Dr]::mouse_event(0x8001, [int](($f.L + $x + 0.5) * 65536 / $screen.Width), [int](($f.T + $y + 0.5) * 65536 / $screen.Height), 0, $z)
      } while ($at -lt 1)
      [Dr]::mouse_event($buttons[$b][1], 0, 0, 0, $z)
    }
    'key' {
      $keys = $rest -split '\+' | ForEach-Object { [byte][int][Windows.Forms.Keys]$(switch ($_) { 'Ctrl' { 'ControlKey' } 'Shift' { 'ShiftKey' } default { $_ } }) }
      foreach ($k in $keys) { Key $k $true }; Start-Sleep -Milliseconds 40; [array]::Reverse($keys); foreach ($k in $keys) { Key $k $false }
    }
    'size' { if ($rest -eq 'max') { [void][Dr]::ShowWindow($h, 3) } else { [void][Dr]::ShowWindow($h, 9); $w, $hh = $rest -split ','; [void][Dr]::MoveWindow($h, 0, 0, [int]$w, [int]$hh, $true) } }
    { $_ -in 'id', 'name', 'button' } {
      $prop = if ($what -eq 'id') { [Windows.Automation.AutomationElement]::AutomationIdProperty } else { [Windows.Automation.AutomationElement]::NameProperty }
      $cond = New-Object Windows.Automation.PropertyCondition($prop, $rest); $e = $null
      if ($what -eq 'button') { $cond = New-Object Windows.Automation.AndCondition($cond, (New-Object Windows.Automation.PropertyCondition([Windows.Automation.AutomationElement]::ControlTypeProperty, [Windows.Automation.ControlType]::Button))) }
      for ($i = 0; $i -lt 20 -and -not $e; $i++) { $e = [Windows.Automation.AutomationElement]::FromHandle($h).FindAll('Descendants', $cond) | Sort-Object { $_.Current.ControlType -eq [Windows.Automation.ControlType]::Text } | Select-Object -First 1; if (-not $e) { Start-Sleep -Milliseconds 150 } }
      if (-not $e) { "not found: $rest"; continue }
      $pat = $null
      if ($e.TryGetCurrentPattern([Windows.Automation.InvokePattern]::Pattern, [ref]$pat)) { $pat.Invoke() }
      elseif ($e.TryGetCurrentPattern([Windows.Automation.TogglePattern]::Pattern, [ref]$pat)) { $pat.Toggle() }
      elseif ($e.TryGetCurrentPattern([Windows.Automation.SelectionItemPattern]::Pattern, [ref]$pat)) { $pat.Select() }
      elseif ($e.TryGetCurrentPattern([Windows.Automation.ExpandCollapsePattern]::Pattern, [ref]$pat)) { $pat.Expand() }
      else { "can't press: $rest" }
    }
    'tap' {
      $cond = New-Object Windows.Automation.PropertyCondition([Windows.Automation.AutomationElement]::AutomationIdProperty, $rest); $e = $null
      for ($i = 0; $i -lt 20 -and -not $e; $i++) { $e = [Windows.Automation.AutomationElement]::FromHandle($h).FindFirst('Descendants', $cond); if (-not $e) { Start-Sleep -Milliseconds 150 } }
      if (-not $e) { "not found: $rest"; continue }
      $r = $e.Current.BoundingRectangle; $f = Frame; To ($r.X + $r.Width / 2 - $f.L) ($r.Y + $r.Height / 2 - $f.T)
      [Dr]::mouse_event(2, 0, 0, 0, $z); Start-Sleep -Milliseconds 60; [Dr]::mouse_event(4, 0, 0, 0, $z)
    }
    'shot' { & "$PSScriptRoot\shot.ps1" -Out $rest }
    default { "unknown step: $s" }
  }
}
