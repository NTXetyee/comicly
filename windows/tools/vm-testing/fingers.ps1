param([Parameter(Mandatory)][string]$Data, [Parameter(Mandatory)][string]$Trace)
# Scrolls, flings and pinches the demo webtoon in the long strip with simulated fingers, on fresh data, and writes what the strip
# drew to -Trace (read it with trace.py). Touch goes the same way as a trackpad: the viewer's own gestures. It doesn't take the mouse.
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
Add-Type @"
using System; using System.Diagnostics; using System.Runtime.InteropServices; using System.Threading;
public static class Fi {
  [StructLayout(LayoutKind.Sequential)] public struct PT { public int x, y; }
  [StructLayout(LayoutKind.Sequential)] public struct R { public int L, T, Right, B; }
  [StructLayout(LayoutKind.Sequential)] public struct PI { public int type; public uint id, frame; public int flags; public IntPtr dev, hwnd; public PT px, hm, pxr, hmr; public uint time, hist; public int data; public uint keys; public ulong perf; public int change; }
  [StructLayout(LayoutKind.Sequential)] public struct TI { public PI p; public int tflags, mask; public R contact, raw; public uint orient, pressure; }
  [DllImport("user32.dll", SetLastError=true)] static extern bool InitializeTouchInjection(uint n, uint mode);
  [DllImport("user32.dll", SetLastError=true)] static extern bool InjectTouchInput(uint n, [In] TI[] c);
  [DllImport("user32.dll")] static extern IntPtr WindowFromPoint(PT p);
  [DllImport("user32.dll")] static extern IntPtr GetAncestor(IntPtr h, uint f);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool GetWindowRect(IntPtr h, out R r);
  [DllImport("winmm.dll")] static extern uint timeBeginPeriod(uint ms);
  static bool ready;
  static TI At(uint id, double x, double y, int flags) { var t = new TI(); t.p.type = 2; t.p.id = id; t.p.px = new PT { x = (int)Math.Round(x), y = (int)Math.Round(y) }; t.p.flags = flags; return t; }
  // Each finger goes from (x1,y1) to (x2,y2) at an even speed, a position every 7 ms as the trackpad sends them.
  public static string Move(IntPtr top, double[] f, int ms, bool stop) {
    if (!ready) { timeBeginPeriod(1); if (!InitializeTouchInjection(4, 3)) return "init " + Marshal.GetLastWin32Error(); ready = true; }
    int n = f.Length / 4; for (int i = 0; i < n; i++) if (GetAncestor(WindowFromPoint(new PT { x = (int)f[4*i], y = (int)f[4*i+1] }), 2) != top) return "another window is there";
    var c = new TI[n]; Func<double, int, TI[]> set = (a, fl) => { for (int i = 0; i < n; i++) c[i] = At((uint)i, f[4*i] + (f[4*i+2] - f[4*i]) * a, f[4*i+1] + (f[4*i+3] - f[4*i+1]) * a, fl); return c; };
    if (!InjectTouchInput((uint)n, set(0, 0x10000 | 2 | 4))) return "down " + Marshal.GetLastWin32Error();
    var w = Stopwatch.StartNew(); int k = 1;
    while (w.ElapsedMilliseconds < ms) { while (w.Elapsed.TotalMilliseconds < k * 7.1) Thread.SpinWait(200); k++; InjectTouchInput((uint)n, set(Math.Min(1, w.Elapsed.TotalMilliseconds / ms), 0x20000 | 2 | 4)); }
    if (stop) for (int i = 0; i < 12; i++) { Thread.Sleep(8); InjectTouchInput((uint)n, set(1, 0x20000 | 2 | 4)); }
    return InjectTouchInput((uint)n, set(1, 0x40000)) ? "ok" : "up " + Marshal.GetLastWin32Error(); }
}
"@
[void][Fi]::SetProcessDPIAware(); $AE = [Windows.Automation.AutomationElement]; $Tree = [Windows.Automation.TreeScope]
New-Item -ItemType Directory -Force $Data | Out-Null
$env:COMICLY_DATA_DIR = $Data; $env:COMICLY_DEMO_SOURCES = "1"; $env:COMICLY_INPUT_LOG = "1"; $env:COMICLY_STRIP_TRACE = $Trace
$p = Start-Process C:\comicly-test\Comicly.exe -PassThru
function Find([string]$Id, [int]$Sec = 15, [switch]$Optional) { $c = New-Object Windows.Automation.PropertyCondition($AE::AutomationIdProperty, $Id); $end = (Get-Date).AddSeconds($Sec)
  while ((Get-Date) -lt $end) { $p.Refresh(); if ($p.HasExited) { throw "Comicly exited" }; if ($p.MainWindowHandle -ne 0) { $e = $AE::FromHandle($p.MainWindowHandle).FindFirst($Tree::Descendants, $c); if ($e) { return $e } }; Start-Sleep -Milliseconds 100 }; if (-not $Optional) { throw "Not found: $Id" } }
function Press($e) { $q = $null; if ($e.TryGetCurrentPattern([Windows.Automation.InvokePattern]::Pattern, [ref]$q)) { $q.Invoke() } else { $e.GetCurrentPattern([Windows.Automation.SelectionItemPattern]::Pattern).Select() } }
function Mark($t) { "$((Get-Date).ToString('HH:mm:ss.fff')) TEST $t" }
try {
  if ($b = Find "OnboardingPrimary" 5 -Optional) { Press $b; [void](Find "OnboardingConnectTracker"); Press (Find "OnboardingSkip"); [void](Find "OnboardingAddList"); Press (Find "OnboardingSkip"); [void](Find "OnboardingUpscaleDevice"); Press (Find "OnboardingPrimary") }
  Press (Find "Nav_browse"); Press (Find "comicly.demo"); $r = Find "SourceResults"; $li = New-Object Windows.Automation.PropertyCondition($AE::ControlTypeProperty, [Windows.Automation.ControlType]::ListItem)
  $item = $null; for ($i = 0; $i -lt 60 -and -not $item; $i++) { $item = $r.FindFirst($Tree::Descendants, $li); Start-Sleep -Milliseconds 100 }; Press $item; Press (Find "ResumeReading"); $v = Find "ReaderPages"; Start-Sleep 1
  $h = $p.MainWindowHandle; [void][Fi]::SetForegroundWindow($h); Start-Sleep -Milliseconds 300; $b = $v.Current.BoundingRectangle; $x = $b.X + $b.Width / 2; $y = $b.Y + $b.Height / 2; $H2 = $b.Height
  Mark "slow scroll"; [Fi]::Move($h, @($x, ($y + $H2 * 0.35), $x, ($y - $H2 * 0.35)), 1500, $true); Start-Sleep -Milliseconds 300
  Mark "steady scroll"; [Fi]::Move($h, @($x, ($y + $H2 * 0.4), $x, ($y - $H2 * 0.4)), 500, $true); Start-Sleep -Milliseconds 300
  Mark "fling"; [Fi]::Move($h, @($x, ($y + $H2 * 0.3), $x, ($y - $H2 * 0.3)), 180, $false); Start-Sleep -Milliseconds 1800
  Mark "pinch out"; [Fi]::Move($h, @(($x - 60), ($y + 40), ($x - 250), ($y + 200), ($x + 60), ($y - 40), ($x + 250), ($y - 200)), 900, $true); Start-Sleep -Milliseconds 400
  Mark "scroll zoomed"; [Fi]::Move($h, @($x, ($y + $H2 * 0.3), ($x + 60), ($y - $H2 * 0.3)), 600, $true); Start-Sleep -Milliseconds 300
  Mark "pinch in"; [Fi]::Move($h, @(($x - 250), ($y + 200), ($x - 80), ($y + 60), ($x + 250), ($y - 200), ($x + 80), ($y - 60)), 900, $true); Start-Sleep -Milliseconds 700
  Mark "end"
}
catch { "FAILED: $($_.Exception.Message) line $($_.InvocationInfo.ScriptLineNumber)" }
finally { if (-not $p.HasExited) { $p.CloseMainWindow() | Out-Null; if (-not $p.WaitForExit(6000)) { $p.Kill(); "had to be ended" } } }
