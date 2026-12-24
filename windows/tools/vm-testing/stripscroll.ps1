param([string]$Data = "strip1", [switch]$NoUpscale, [int]$Notches = 60, [int]$EveryMs = 140, [int]$Chapters = 1, [string]$Pages, [string]$Exe = "C:\comicly-test\Comicly.exe", [switch]$Keep, [switch]$Back, [switch]$Anime4K, [int]$Burst)
# Scrolls the demo webtoon in long strip with real wheel input while pages are being upscaled, on fresh data,
# (-Pages <folder from makepages.py>: a downloaded chapter with those pages, the size of a real one)
# (-Back: then scrolls up again, over pages whose upscaled files exist already)
# (-Burst n: pauses for a second after every n notches, as a reader does)
# (-Anime4K: with that model instead of animevideov3)
# and summarizes the frame times from input.log. It takes the mouse for about 15 s a chapter.
$ErrorActionPreference = "Stop"
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class SW {
  [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint flags, int dx, int dy, int data, UIntPtr extra);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern bool MoveWindow(IntPtr h, int x, int y, int w, int hh, bool r);
}
'@
[SW]::SetProcessDPIAware() | Out-Null
$base = if ($env:COMICLY_TEST_DATA) { $env:COMICLY_TEST_DATA } else { Join-Path $env:USERPROFILE "comicly-test-data" }
$dir = Join-Path $base $Data
if (Test-Path $dir) { Remove-Item $dir -Recurse -Force }
New-Item -ItemType Directory -Force $dir | Out-Null
$env:COMICLY_DATA_DIR = $dir; $env:COMICLY_DEMO_SOURCES = "1"; $env:COMICLY_INPUT_LOG = "1"
$p = Start-Process $Exe -PassThru
$AE = [Windows.Automation.AutomationElement]; $Tree = [Windows.Automation.TreeScope]
function Wait-Element([string]$Id, [int]$Seconds = 25, [switch]$Optional) {
  $cond = New-Object Windows.Automation.PropertyCondition($AE::AutomationIdProperty, $Id)
  $end = (Get-Date).AddSeconds($Seconds)
  while ((Get-Date) -lt $end) {
    $p.Refresh()
    if ($p.HasExited) { throw "Comicly exited" }
    if ($p.MainWindowHandle -ne 0) {
      $e = $AE::FromHandle($p.MainWindowHandle).FindFirst($Tree::Descendants, $cond)
      if ($e) { return $e }
    }
    Start-Sleep -Milliseconds 150
  }
  if (-not $Optional) { throw "Not found: $Id" }
}
function Invoke-Element($e) {
  $pat = $null
  if ($e.TryGetCurrentPattern([Windows.Automation.InvokePattern]::Pattern, [ref]$pat)) { $pat.Invoke() }
  elseif ($e.TryGetCurrentPattern([Windows.Automation.TogglePattern]::Pattern, [ref]$pat)) { $pat.Toggle() }
  elseif ($e.TryGetCurrentPattern([Windows.Automation.SelectionItemPattern]::Pattern, [ref]$pat)) { $pat.Select() }
  else { throw "Can't invoke $($e.Current.AutomationId)" }
}
function Get-FirstItem($e) {
  $c = New-Object Windows.Automation.PropertyCondition($AE::ControlTypeProperty, [Windows.Automation.ControlType]::ListItem)
  for ($i = 0; $i -lt 100; $i++) { $x = $e.FindFirst($Tree::Descendants, $c); if ($x) { return $x }; Start-Sleep -Milliseconds 150 }
  throw "No items"
}
try {
  Invoke-Element (Wait-Element "OnboardingPrimary")
  Wait-Element "OnboardingConnectTracker" | Out-Null; Invoke-Element (Wait-Element "OnboardingSkip")
  Wait-Element "OnboardingAddList" | Out-Null; Invoke-Element (Wait-Element "OnboardingSkip")
  Wait-Element "OnboardingUpscaleDevice" | Out-Null; Invoke-Element (Wait-Element "OnboardingPrimary")
  Wait-Element "LibraryEmptyState" | Out-Null
  [SW]::MoveWindow($p.MainWindowHandle, 0, 0, 1700, 1300, $true) | Out-Null
  Invoke-Element (Wait-Element "Nav_browse"); Invoke-Element (Wait-Element "comicly.demo")
  Invoke-Element (Get-FirstItem (Wait-Element "SourceResults")); Wait-Element "TitleName" | Out-Null
  if ($Pages) {
    $dd = Wait-Element "TitleDownload"
    $entry = $null
    for ($i = 0; $i -lt 6 -and -not $entry; $i++) {
      [SW]::SetForegroundWindow($p.MainWindowHandle) | Out-Null
      try { $dd.GetCurrentPattern([Windows.Automation.ExpandCollapsePattern]::Pattern).Expand() } catch { }
      $entry = Wait-Element "DownloadUnread" -Seconds 3 -Optional
    }
    if (-not $entry) { throw "The Download menu didn't open" }
    Invoke-Element $entry
    $want = $null
    for ($i = 0; $i -lt 200 -and -not $want; $i++) { Start-Sleep -Milliseconds 200; $want = Get-ChildItem (Join-Path $dir "downloads") -Recurse -Filter manifest.json -ErrorAction SilentlyContinue | Where-Object { $_.DirectoryName -notlike "*.tmp*" } }
    Start-Sleep 12  # the other chapters
    foreach ($m in Get-ChildItem (Join-Path $dir "downloads") -Recurse -Filter manifest.json) {
      $json = Get-Content $m.FullName -Raw | ConvertFrom-Json
      $image = $json.pages | Where-Object { $_.file } | Select-Object -First 1
      $list = foreach ($f in Get-ChildItem $Pages -Filter *.jpg | Sort-Object Name) {
        Copy-Item $f.FullName $m.DirectoryName
        $c = $image.PSObject.Copy(); $c.file = $f.Name; $c
      }
      $json.pages = @($list)
      [IO.File]::WriteAllText($m.FullName, ($json | ConvertTo-Json -Depth 6))
    }
    "chapters with real-size pages: $(@(Get-ChildItem (Join-Path $dir 'downloads') -Recurse -Filter manifest.json).Count)"
  }
  $item = Get-FirstItem (Wait-Element "Chapters")
  $pat = $null; if ($item.TryGetCurrentPattern([Windows.Automation.ScrollItemPattern]::Pattern, [ref]$pat)) { $pat.ScrollIntoView() }
  Start-Sleep -Milliseconds 500
  [SW]::SetForegroundWindow($p.MainWindowHandle) | Out-Null
  Start-Sleep -Milliseconds 300
  if ([SW]::GetForegroundWindow() -ne $p.MainWindowHandle) { throw "Comicly isn't in front; click nothing" }
  $r = $item.Current.BoundingRectangle
  [SW]::SetCursorPos([int]($r.X + $r.Width / 3), [int]($r.Y + $r.Height / 2)) | Out-Null
  foreach ($k in 1, 2) { [SW]::mouse_event(2, 0, 0, 0, [UIntPtr]::Zero); [SW]::mouse_event(4, 0, 0, 0, [UIntPtr]::Zero); Start-Sleep -Milliseconds 80 }
  $strip = Wait-Element "ReaderPages"
  Start-Sleep 2
  if (-not $NoUpscale) {
    Invoke-Element (Wait-Element "ReaderSettings")
    $t = Wait-Element "UpscaleTitle"; $tp = $t.GetCurrentPattern([Windows.Automation.TogglePattern]::Pattern)
    # A first run measures the graphics card before upscaling can be turned on.
    for ($i = 0; $i -lt 150 -and -not $t.Current.IsEnabled; $i++) { Start-Sleep -Milliseconds 200 }
    "upscale switch: enabled=$($t.Current.IsEnabled) was=$($tp.Current.ToggleState)"
    if ($tp.Current.ToggleState -ne 'On') { $tp.Toggle() }
    if ($Anime4K) {
      Start-Sleep -Milliseconds 400
      $box = Wait-Element "UpscaleModel"
      $box.GetCurrentPattern([Windows.Automation.ExpandCollapsePattern]::Pattern).Expand()
      $byName = New-Object Windows.Automation.PropertyCondition($AE::NameProperty, "Anime4K")
      $choice = $null
      for ($i = 0; $i -lt 20 -and -not $choice; $i++) { Start-Sleep -Milliseconds 150; $choice = $box.FindFirst($Tree::Descendants, $byName) }
      $choice.GetCurrentPattern([Windows.Automation.SelectionItemPattern]::Pattern).Select()
      Start-Sleep -Milliseconds 400
      "model: $($box.GetCurrentPattern([Windows.Automation.SelectionPattern]::Pattern).Current.GetSelection()[0].Current.Name)"
    }
    Start-Sleep -Milliseconds 400
    Invoke-Element (Wait-Element "ReaderSettings")
  }
  $r = $strip.Current.BoundingRectangle
  [SW]::SetCursorPos([int]($r.X + $r.Width / 2), [int]($r.Y + $r.Height / 2)) | Out-Null
  for ($c = 1; $c -le $Chapters; $c++) {
    Add-Content (Join-Path $dir "input.log") "$((Get-Date).ToString('HH:mm:ss.fff')) TEST scroll start $c"
    for ($i = 0; $i -lt $Notches; $i++) {
      if ([SW]::GetForegroundWindow() -ne $p.MainWindowHandle) { "stopped: another window came to the front"; break }
      [SW]::mouse_event(0x0800, 0, 0, -120, [UIntPtr]::Zero); Start-Sleep -Milliseconds $EveryMs
        if ($Burst -and ($i + 1) % $Burst -eq 0) { Start-Sleep -Milliseconds 1000 }
    }
    Start-Sleep -Milliseconds 700
    Add-Content (Join-Path $dir "input.log") "$((Get-Date).ToString('HH:mm:ss.fff')) TEST scroll end $c"
    if ($Back) {
      Add-Content (Join-Path $dir "input.log") "$((Get-Date).ToString('HH:mm:ss.fff')) TEST back start $c"
      for ($i = 0; $i -lt $Notches; $i++) {
        if ([SW]::GetForegroundWindow() -ne $p.MainWindowHandle) { "stopped: another window came to the front"; break }
        [SW]::mouse_event(0x0800, 0, 0, 120, [UIntPtr]::Zero); Start-Sleep -Milliseconds $EveryMs
        if ($Burst -and ($i + 1) % $Burst -eq 0) { Start-Sleep -Milliseconds 1000 }
      }
      Start-Sleep -Milliseconds 700
      Add-Content (Join-Path $dir "input.log") "$((Get-Date).ToString('HH:mm:ss.fff')) TEST back end $c"
    }
    if ($c -lt $Chapters) { Invoke-Element (Wait-Element "StripNextChapter"); Start-Sleep 1 }
  }
}
finally { if (-not $Keep -and -not $p.HasExited) { $p.CloseMainWindow() | Out-Null; if (-not $p.WaitForExit(4000)) { $p.Kill() } } }
$log = Get-Content (Join-Path $dir "input.log")
foreach ($phase in @("scroll") + $(if ($Back) { "back" })) {
  $on = $false; $frames = 0; $missed = 0; $worst = 0; $shown = 0; $ui = 0
  foreach ($l in $log) {
    if ($l -match "TEST $phase start") { $on = $true } elseif ($l -match "TEST $phase end") { $on = $false }
    elseif ($on -and $l -match 'STRIP frames=(\d+) missed=(\d+) worst=([\d.,]+)ms') { $frames += [int]$Matches[1]; $missed += [int]$Matches[2]; $worst = [Math]::Max($worst, [double]::Parse($Matches[3].Replace(',', '.'), [Globalization.CultureInfo]::InvariantCulture)) }
    elseif ($on -and $l -match 'UI frame gap') { $ui++ }
    elseif ($on -and $l -match 'upscaled shown') { $shown++ }
  }
  "${phase}: strip drew $frames frames, missed $missed refreshes, longest frame $worst ms; upscaled pages shown: $shown; hitches of the app's own thread behind it: $ui"
}
"log: $(Join-Path $dir 'input.log')"
