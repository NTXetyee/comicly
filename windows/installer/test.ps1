# Installs, updates, repairs and uninstalls Comicly for real and compares the PC before and after. Only for a machine
# nobody uses (GitHub's runner): it changes Program Files, the registry and the current user's Comicly data.
param([Parameter(Mandatory)][string]$Setup, [Parameter(Mandatory)][string]$Newer, [Parameter(Mandatory)][string]$Shots)
$ErrorActionPreference = 'Stop'
if (-not $env:GITHUB_ACTIONS) { throw 'This test is only for GitHub''s runner.' }
$app = "$env:ProgramFiles\Comicly"; $exe = "$app\Comicly.exe"; $data = "$env:LOCALAPPDATA\Comicly"
$docs = [Environment]::GetFolderPath('MyDocuments'); $picked = "$env:USERPROFILE\Picked"
$key = 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Uninstall\{6E5B0C1A-7C0D-4B52-9C1F-6B9C0E6B7A31}_is1'
$desktops = [Environment]::GetFolderPath('CommonDesktopDirectory'), [Environment]::GetFolderPath('Desktop')
$script:bad = 0
New-Item -ItemType Directory -Force $Shots | Out-Null

function Check([string]$What, [bool]$Ok) { if ($Ok) { "  ok    $What" } else { "  FAIL  $What"; $script:bad++ } }
function Step([string]$What) { "`n== $What" }
function Run([string]$File, [string[]]$With) {
  $p = Start-Process $File $With -PassThru; if (-not $p.WaitForExit(240000)) { throw "$File didn't end" }; $p.ExitCode
}
function Remove-Comicly([string[]]$With) {
  $code = Run "$app\unins000.exe" (@('/VERYSILENT', '/SUPPRESSMSGBOXES') + $With)
  # The uninstaller goes on in a copy of itself.
  for ($i = 0; $i -lt 120 -and ((Test-Path $app) -or (Get-Process '_unins*', '_iu*' -ErrorAction SilentlyContinue)); $i++) { Start-Sleep -Milliseconds 500 }
  $code
}
function Shortcuts { @(Get-ChildItem $desktops -Filter '*omicly*' -ErrorAction SilentlyContinue).Count }
# Notes Windows keeps by itself about every program that ran or had a shortcut; it does so for other apps too.
$windowsOwn = '*\Search\JumplistData', '*\UFH\SHC', '*\Shell\MuiCache'
# Everything that names Comicly outside the program folder and its data.
function Traces {
  $roots = "$env:ProgramData\Microsoft\Windows\Start Menu", "$env:APPDATA\Microsoft\Windows\Start Menu", $env:ProgramFiles, ${env:ProgramFiles(x86)}, $env:TEMP, $env:LOCALAPPDATA, $env:APPDATA, $env:ProgramData + '\Comicly'
  $roots + $desktops | Where-Object { Test-Path $_ } | ForEach-Object { Get-ChildItem $_ -Force -ErrorAction SilentlyContinue } |
    Where-Object { $_.Name -like '*comicly*' } | ForEach-Object { "file $($_.FullName)" }
  Get-ChildItem "$env:ProgramData\Microsoft\Windows\Start Menu\Programs" -Filter '*omicly*' -Recurse | ForEach-Object { "file $($_.FullName)" }
  foreach ($r in 'HKCU\Software', 'HKLM\Software\Microsoft\Windows\CurrentVersion\Uninstall', 'HKLM\Software\Classes', 'HKLM\Software\Microsoft\Windows\CurrentVersion\App Paths') {
    reg query $r /s /f comicly 2>$null | Where-Object { $k = $_; $k -like 'HKEY*' -and -not ($windowsOwn | Where-Object { $k -like $_ }) } | ForEach-Object { "registry $_" }
  }
}
function SignIns {
  [void][Windows.Security.Credentials.PasswordVault, Windows.Security.Credentials, ContentType = WindowsRuntime]
  @((New-Object Windows.Security.Credentials.PasswordVault).RetrieveAll() | Where-Object Resource -eq 'Comicly').Count
}
function Open-Comicly {
  $p = Start-Process $exe -PassThru
  for ($i = 0; $i -lt 120; $i++) { Start-Sleep -Milliseconds 500; $p.Refresh(); if ($p.HasExited) { throw "Comicly ended with $($p.ExitCode)" }; if ($p.MainWindowHandle -ne 0) { break } }
  Start-Sleep 8; $p
}
function Shot([string]$Name) {
  Add-Type -AssemblyName System.Windows.Forms, System.Drawing
  $b = [Windows.Forms.Screen]::PrimaryScreen.Bounds; $bmp = New-Object Drawing.Bitmap $b.Width, $b.Height
  $g = [Drawing.Graphics]::FromImage($bmp); $g.CopyFromScreen(0, 0, 0, 0, $bmp.Size); $bmp.Save("$Shots\$Name.png"); $g.Dispose(); $bmp.Dispose()
}
Add-Type -AssemblyName UIAutomationClient, UIAutomationTypes
$AE = [Windows.Automation.AutomationElement]
function Find-In($Parent, [string]$Name, [int]$Seconds = 60) {
  $c = New-Object Windows.Automation.PropertyCondition($AE::NameProperty, $Name)
  for ($i = 0; $i -lt $Seconds * 4; $i++) { $e = $Parent.FindFirst('Descendants', $c); if ($e) { return $e }; Start-Sleep -Milliseconds 250 }
  Shot 'not-found'; throw "Not on screen: $Name"
}
# The setup program's buttons are windows of their own that UI Automation can find but not press.
Add-Type @'
using System; using System.Runtime.InteropServices;
public static class Msg {
  [DllImport("user32.dll")] public static extern bool PostMessageW(IntPtr h, uint m, IntPtr w, IntPtr l);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll")] public static extern int GetDlgCtrlID(IntPtr h);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void mouse_event(uint f, int x, int y, int d, UIntPtr e);
  [DllImport("user32.dll")] public static extern IntPtr GetParent(IntPtr h);
  [DllImport("user32.dll")] public static extern IntPtr SendMessageW(IntPtr h, uint m, IntPtr w, IntPtr l);
}
'@
function Press($e) {
  $h = [IntPtr]$e.Current.NativeWindowHandle
  if ($h -eq [IntPtr]::Zero) { throw "Can't press $($e.Current.Name)" }
  [void][Msg]::PostMessageW($h, 0xF5, [IntPtr]::Zero, [IntPtr]::Zero) # BM_CLICK
}
# A message box takes its answer as a command.
function Answer($e) { $h = [IntPtr]$e.Current.NativeWindowHandle; [void][Msg]::PostMessageW([Msg]::GetParent($h), 0x111, [IntPtr][Msg]::GetDlgCtrlID($h), $h) }
function Test-Ticked($e) { [Msg]::SendMessageW([IntPtr]$e.Current.NativeWindowHandle, 0xF0, [IntPtr]::Zero, [IntPtr]::Zero) -eq [IntPtr]1 } # BM_GETCHECK

# The uninstaller's last message: on top of everything, and OK ends it.
function Close-LastMessage([string]$Name) {
  $c = New-Object Windows.Automation.AndCondition @(
    (New-Object Windows.Automation.PropertyCondition($AE::ClassNameProperty, '#32770')), (New-Object Windows.Automation.PropertyCondition($AE::NameProperty, 'Uninstall')))
  $box = $null; for ($i = 0; $i -lt 360 -and -not $box; $i++) { $box = $AE::RootElement.FindFirst('Descendants', $c); Start-Sleep -Milliseconds 250 }
  if (-not $box) { Shot 'no-message'; throw 'The last message never came' }
  Start-Sleep 1; Shot $Name
  Check 'its last message is in front' ([Msg]::GetForegroundWindow() -eq [IntPtr]$box.Current.NativeWindowHandle)
  Answer (Find-In $box 'OK' 5)
  $since = Get-Date
  while (($open = @(Get-Process '_unins*', 'unins*' -ErrorAction SilentlyContinue)) -and ((Get-Date) - $since).TotalSeconds -lt 40) { Start-Sleep -Milliseconds 250 }
  if ($open) { Shot "$Name-still-open"; $open | ForEach-Object { "  open: $($_.Name) '$($_.MainWindowTitle)'" } }
  Check 'the uninstaller has closed' (-not $open)
}

Step 'Before'
$before = @(Traces); $before
Check 'no library yet' (-not (Test-Path $data))

Step 'Install, as a reader does'
$s = Start-Process $Setup -PassThru
$install = Find-In $AE::RootElement 'Install'; Start-Sleep 1; Shot '1-setup'; Press $install
$finish = Find-In $AE::RootElement 'Finish' 240; Start-Sleep 1; Shot '2-installed'
Press $finish; [void]$s.WaitForExit(30000)
for ($i = 0; $i -lt 60 -and -not (Get-Process Comicly -ErrorAction SilentlyContinue | Where-Object MainWindowHandle); $i++) { Start-Sleep -Milliseconds 500 }
Start-Sleep 8; Shot '3-opened'
Check 'it opens after Finish' (@(Get-Process Comicly -ErrorAction SilentlyContinue).Count -gt 0)
Check 'in Program Files' (Test-Path $exe)
Check 'one desktop shortcut' ((Shortcuts) -eq 1)
Check 'in the Start menu' (Test-Path "$env:ProgramData\Microsoft\Windows\Start Menu\Programs\Comicly.lnk")
$k = Get-ItemProperty $key; "  listed as $($k.DisplayName) $($k.DisplayVersion), $([int]($k.EstimatedSize / 1024)) MB, by $($k.Publisher)"
Check 'under Installed apps' ($k.DisplayName -eq 'Comicly' -and $k.UninstallString -like '*/ASK')
Check 'it made its library' (Test-Path "$data\comicly.db")

Step 'Update while Comicly is open, without the desktop shortcut'
Get-ChildItem $desktops -Filter '*omicly*' | Remove-Item
$size = (Get-Item "$data\comicly.db").Length
$code = Run $Newer @('/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART')
Check 'the update ran' ($code -eq 0)
Check 'the new version is listed' ((Get-ItemProperty $key).DisplayVersion -eq '99.0.0')
Check 'Comicly was closed' (@(Get-Process Comicly -ErrorAction SilentlyContinue).Count -eq 0)
Check 'and closed normally' (-not (Test-Path "$data\running"))
Check 'the library is still there' ((Test-Path "$data\comicly.db") -and (Get-Item "$data\comicly.db").Length -ge $size)
Check 'the deleted shortcut stays away' ((Shortcuts) -eq 0)
Check 'listed once' (@(Get-ChildItem (Split-Path $key) | Where-Object { $_.GetValue('DisplayName') -eq 'Comicly' }).Count -eq 1)

Step 'Repair, by window: a missing file comes back'
Remove-Item "$app\Comicly.Core.dll"
$s = Start-Process $Newer -PassThru
$install = Find-In $AE::RootElement 'Install'; Start-Sleep 1; Shot '2-update'; Press $install
$finish = Find-In $AE::RootElement 'Finish' 240; Start-Sleep 1; Shot '2-updated'
Press $finish
Check 'setup ran' ($s.WaitForExit(30000))
for ($i = 0; $i -lt 60 -and -not ($p = Get-Process Comicly -ErrorAction SilentlyContinue | Where-Object MainWindowHandle); $i++) { Start-Sleep -Milliseconds 500 }
Start-Sleep 8
Check 'the file is back' (Test-Path "$app\Comicly.Core.dll")
Check 'Comicly starts again' ($p -and -not $p.HasExited)

Step 'Uninstall and keep the library, while Comicly is open'
Check 'Windows knew it for notifications' (@(reg query 'HKCU\Software\Classes\AppUserModelId' /s /f comicly 2>$null | Where-Object { $_ -like 'HKEY*' }).Count -gt 0)
[void](Remove-Comicly @())
Check 'the program folder is gone' (-not (Test-Path $app))
Check 'the library stays' (Test-Path "$data\comicly.db")
$left = @(Traces | Where-Object { $before -notcontains $_ -and $_ -ne "file $data" }); $left
Check 'nothing else is left' ($left.Count -eq 0)

Step 'Another administrator uninstalls: the data of the desktop''s user goes'
Check 'setup ran' ((Run $Setup @('/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART')) -eq 0)
$p = Open-Comicly; [void]$p.CloseMainWindow(); [void]$p.WaitForExit(15000)
$password = ConvertTo-SecureString ('Aa1!' + [Guid]::NewGuid().ToString('N')) -AsPlainText -Force
New-LocalUser 'other' -Password $password | Out-Null; Add-LocalGroupMember 'Administrators' 'other'
$other = New-Object Management.Automation.PSCredential "$env:COMPUTERNAME\other", $password
# As Windows does it: the other account, with its full administrator rights, on this user's desktop.
Set-ItemProperty 'HKLM:\Software\Microsoft\Windows\CurrentVersion\Policies\System' ConsentPromptBehaviorAdmin 0
$said = "$env:PUBLIC\other.txt"
"whoami > '$said'; (whoami /groups | Select-String 'Mandatory Label').Line >> '$said'
`$p = Start-Process '$exe' '--clean-up', '--data' -PassThru; [void]`$p.WaitForExit(90000); 'code ' + `$p.ExitCode >> '$said'" | Set-Content "$env:PUBLIC\inner.ps1"
$inner = "-NoProfile -ExecutionPolicy Bypass -File $env:PUBLIC\inner.ps1"
$p = Start-Process powershell "-NoProfile -Command Start-Process powershell '$inner' -Verb RunAs -Wait" -Credential $other -WorkingDirectory 'C:\' -PassThru
[void]$p.WaitForExit(120000); Get-Content $said | ForEach-Object { "  $_" }
Check 'the clean-up says all is well' ((Get-Content $said -Raw) -match 'code 0')
Check 'the library is gone' (-not (Test-Path $data))
Check 'the notification entries are gone' (@(reg query 'HKCU\Software\Classes\AppUserModelId' /s /f comicly 2>$null | Where-Object { $_ -like 'HKEY*' }).Count -eq 0)
[void](Remove-Comicly @()); Remove-LocalUser 'other'

Step 'Install again, with sign-ins, downloads and a backup; delete everything'
Check 'setup ran' ((Run $Setup @('/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART')) -eq 0)
Check 'the desktop shortcut is back' ((Shortcuts) -eq 1)
$p = Open-Comicly; [void]$p.CloseMainWindow(); [void]$p.WaitForExit(15000)
[void][Windows.Security.Credentials.PasswordVault, Windows.Security.Credentials, ContentType = WindowsRuntime]
$vault = New-Object Windows.Security.Credentials.PasswordVault
$vault.Add((New-Object Windows.Security.Credentials.PasswordCredential 'Comicly', 'test', 'not-a-real-token'))
$vault.Add((New-Object Windows.Security.Credentials.PasswordCredential 'SomeoneElse', 'test', 'not-a-real-token'))
New-Item -ItemType Directory -Force "$docs\Comicly\Backups", $picked | Out-Null
Set-Content "$docs\Comicly\Backups\test.comicly" 'x'; Set-Content "$picked\mine.txt" 'x'
$chapter = "$picked\test.source\0123456789abcdef\fedcba9876543210"
New-Item -ItemType Directory -Force $chapter | Out-Null; Set-Content "$chapter\0001.jpg" 'x'; Set-Content "$chapter\manifest.json" '{}'
@'
import sqlite3, sys
db = sqlite3.connect(sys.argv[1])
db.execute("PRAGMA foreign_keys=OFF")
db.execute("INSERT INTO downloaded (title_id, chapter_key, path, page_count, bytes, downloaded_at) VALUES (1, 'c', ?, 1, 1, 0)", [sys.argv[2]])
db.commit()
'@ | Set-Content "$env:RUNNER_TEMP\row.py"
python "$env:RUNNER_TEMP\row.py" "$data\comicly.db" $chapter; if ($LASTEXITCODE) { throw 'no test download' }
Check 'a sign-in is there' ((SignIns) -eq 1)
# Through the command Windows' "Installed apps" runs.
$command = (Get-ItemProperty $key).UninstallString; "  $command"
Start-Process cmd "/c `"$command`"" -WindowStyle Hidden
$box = Find-In $AE::RootElement 'Also delete my library, tracker sign-ins and downloads'; Start-Sleep 1; Shot '4-uninstall'
Check 'the box starts empty' (-not (Test-Ticked $box))
Press (Find-In $AE::RootElement 'Cancel'); Start-Sleep 3
Check 'Cancel changes nothing' ((Test-Path $exe) -and (Test-Path "$data\comicly.db"))
Start-Process cmd "/c `"$command`"" -WindowStyle Hidden
$box = Find-In $AE::RootElement 'Also delete my library, tracker sign-ins and downloads'
Press $box; Start-Sleep 1; Check 'the box can be ticked' (Test-Ticked $box)
Press (Find-In $AE::RootElement 'Uninstall')
Close-LastMessage '5-uninstalled'
Check 'the program folder is gone' (-not (Test-Path $app))
Check 'the library is gone' (-not (Test-Path $data))
Check 'the sign-in is gone' ((SignIns) -eq 0)
Check 'another app''s sign-in stays' (@($vault.RetrieveAll() | Where-Object Resource -eq 'SomeoneElse').Count -eq 1)
Check 'the download is gone' (-not (Test-Path "$picked\test.source"))
Check 'the reader''s own file stays' (Test-Path "$picked\mine.txt")
Check 'the backup stays' (Test-Path "$docs\Comicly\Backups\test.comicly")
$left = @(Traces | Where-Object { $before -notcontains $_ }); $left
Check 'nothing else is left' ($left.Count -eq 0)

Step 'In Turkish: install by window, and the question of the uninstaller'
$remove = "Kald$([char]0x131)r"; $cancel = "$([char]0x130)ptal" # This file has no BOM, so the letters are spelled out.
$s = Start-Process $Setup '/LANG=tr' -PassThru
$install = Find-In $AE::RootElement 'Kur'; Start-Sleep 1; Shot '8-setup-tr'; Press $install
$finish = Find-In $AE::RootElement 'Bitti' 240; Start-Sleep 1; Shot '8-installed-tr'; Press $finish
Check 'setup ran' ($s.WaitForExit(30000))
for ($i = 0; $i -lt 60 -and -not (Get-Process Comicly -ErrorAction SilentlyContinue | Where-Object MainWindowHandle); $i++) { Start-Sleep -Milliseconds 500 }
Start-Process cmd "/c `"$command`"" -WindowStyle Hidden
$no = Find-In $AE::RootElement $cancel; Start-Sleep 1; Shot '8-uninstall-tr'
Check 'the uninstaller asks in Turkish too' ([bool](Find-In $AE::RootElement $remove 5))
Press $no; Start-Sleep 3
Check 'Cancel changes nothing' (Test-Path $exe)
[void](Remove-Comicly @())
Check 'the program folder is gone' (-not (Test-Path $app))

Step 'Comicly updates itself with one click'
Check 'setup ran' ((Run $Setup @('/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART')) -eq 0)
$old = (Get-ItemProperty $key).DisplayVersion
# In GitHub's place: one newer version, and its setup program.
$name = Split-Path $Newer -Leaf; $port = 18457
$feed = ConvertTo-Json -Depth 5 -InputObject @(@{ tag_name = 'windows-v99.0'; html_url = 'https://github.com/NTXetyee/comicly/releases/tag/windows-v99.0'; draft = $false; prerelease = $false; assets = @(@{
  name = $name; size = (Get-Item $Newer).Length; digest = 'sha256:' + (Get-FileHash $Newer -Algorithm SHA256).Hash.ToLower(); browser_download_url = "http://127.0.0.1:$port/$name" }) })
$server = Start-Job -ArgumentList $port, $feed, $Newer {
  param($port, $feed, $file)
  $l = New-Object Net.HttpListener; $l.Prefixes.Add("http://127.0.0.1:$port/"); $l.Start()
  while ($true) {
    $c = $l.GetContext(); $c.Request.RawUrl
    $b = if ($c.Request.RawUrl -eq '/feed') { [Text.Encoding]::UTF8.GetBytes($feed) } else { [IO.File]::ReadAllBytes($file) }
    $c.Response.ContentLength64 = $b.Length
    try { $c.Response.OutputStream.Write($b, 0, $b.Length); $c.Response.Close() } catch { "$_" }
  }
}
$env:COMICLY_UPDATE_FEED = "http://127.0.0.1:$port/feed"
$p = Open-Comicly
function By-Id([string]$Id, [int]$Seconds) {
  $c = New-Object Windows.Automation.PropertyCondition($AE::AutomationIdProperty, $Id)
  for ($i = 0; $i -lt $Seconds * 4; $i++) { $p.Refresh(); $e = $AE::FromHandle($p.MainWindowHandle).FindFirst('Descendants', $c); if ($e) { return $e }; Start-Sleep -Milliseconds 250 }
}
# With the mouse, as the reader does it.
function Invoke-It($e) {
  [void][Msg]::SetForegroundWindow($p.MainWindowHandle); Start-Sleep -Milliseconds 300
  $r = $e.Current.BoundingRectangle; [void][Msg]::SetCursorPos([int]($r.X + $r.Width / 2), [int]($r.Y + $r.Height / 2)); Start-Sleep -Milliseconds 100
  [Msg]::mouse_event(2, 0, 0, 0, [UIntPtr]::Zero); [Msg]::mouse_event(4, 0, 0, 0, [UIntPtr]::Zero); Start-Sleep -Milliseconds 700
}
# A first start asks how to set up; not today.
foreach ($i in 1..6) { if ($e = By-Id 'OnboardingSkip' 1) { Invoke-It $e } elseif ($e = By-Id 'OnboardingPrimary' 1) { Invoke-It $e } else { break } }
Invoke-It (By-Id 'Nav_history' 10)
$update = By-Id 'Nav_update' 90
Receive-Job $server | ForEach-Object { "  asked for $_" }
Check 'the sidebar offers it' ($update -and $update.Current.Name -eq 'Update to v99.0'); Shot '9-offered'
if ($update) {
  Invoke-It $update
  # The old one has a window until it has closed: wait for the new version and for another process.
  $was = $p.Id; $now = $null
  for ($i = 0; $i -lt 360 -and -not $now; $i++) {
    Start-Sleep -Milliseconds 500
    if ((Get-ItemProperty $key).DisplayVersion -eq '99.0.0') { $now = Get-Process Comicly -ErrorAction SilentlyContinue | Where-Object { $_.Id -ne $was -and $_.MainWindowHandle -ne 0 } | Select-Object -First 1 }
  }
  Start-Sleep 6; Shot '9-updated'
  Check "from $old to 99.0.0" ((Get-ItemProperty $key).DisplayVersion -eq '99.0.0')
  $p = $now
  Check 'Comicly is open again' ([bool]$p)
  if ($p) { Check 'on the page it was on' ([bool](By-Id 'ClearHistory' 10)); [void]$p.CloseMainWindow(); [void]$p.WaitForExit(15000) }
}
Remove-Item Env:COMICLY_UPDATE_FEED; Stop-Job $server; Remove-Job $server -Force
[void](Remove-Comicly @())
Check 'the program folder is gone' (-not (Test-Path $app))

foreach ($round in 1..3) {
  Step "Once more through Windows' own way, keeping the library ($round)"
  Check 'setup ran' ((Run $Setup @('/VERYSILENT', '/SUPPRESSMSGBOXES', '/NORESTART')) -eq 0)
  $p = Open-Comicly
  Start-Process cmd "/c `"$command`"" -WindowStyle Hidden
  Press (Find-In $AE::RootElement 'Uninstall'); Close-LastMessage "7-kept-$round"
  Check 'the program is gone, the library stays' (-not (Test-Path $app) -and (Test-Path "$data\comicly.db"))
}

if ($script:bad) { throw "$($script:bad) checks failed" }
"`nAll checks passed."
exit 0 # Not the code of the last search, which is 1 when it finds nothing.
