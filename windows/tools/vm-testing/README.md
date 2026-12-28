# Test helpers for driving the Windows app on a test machine

Small PowerShell scripts used by Claude sessions to test builds in `C:\comicly-test\` with computer use
and UI Automation. Run them with `powershell -NoProfile -ExecutionPolicy Bypass -File <script>`.

| Script | What it does |
|---|---|
| `republish.ps1` | Closes Comicly, clears `C:\comicly-test`, publishes the current x64 Release build there. |
| `launch.ps1 -Data <name> [-Demo]` | Starts the test build with its own data folder (`$env:COMICLY_TEST_DATA\<name>`, default `%USERPROFILE%\comicly-test-data\<name>`), optionally with demo sources, and moves it to 0,0 at 1368×1030. |
| `size.ps1 -W -H [-X -Y]` | Resizes the window in effective pixels (e.g. `-W 640 -H 1000` for a portrait window). |
| `rect.ps1` | Prints the window rect and the screen's work area. |
| `invoke.ps1 -Id <AutomationId>` | Invokes a button through UI Automation (for buttons where clicks don't land). |
| `ctrlkey.ps1 -Vk <code> [-Times n]` | Sends Ctrl + a virtual key (0x6B plus, 0x6D minus, 0x30 zero). |
| `modclick.ps1 -X -Y [-Mod ctrl\|shift]` | Ctrl/Shift-click at screenshot coordinates (1456-wide frame on a 1920 screen). |
| `drive.ps1 <steps>` | Drives the running app with real input: `wheel:-120*5`, `ctrlwheel:120`, `key:Ctrl+D0`, `click:x,y`, `double:`, `right:`, `middle:`, `drag:right,x1,y1,x2,y2`, `flick:right,x1,y1,x2,y2,ms` (lets go while moving), `move:`, `size:w,h` or `size:max`, `id:` / `name:` / `button:` / `tap:` (a control), `wait:ms`, `shot:file.png`. Stops when another window comes to the front. |
| `shot.ps1 -Out <file>` | Picture of the app's window as it is on screen, GPU-drawn pages included. |
| `stripscroll.ps1 -Data <name> [-Pages <folder>] [-Anime4K] [-Back] [-Notches n] [-Burst n] [-Keep] [-Exe path]` | The scroll test: fresh data, the demo webtoon in the strip, upscaling on, real wheel input; prints missed refreshes from `input.log`. |
| `fingers.ps1 -Data <folder> -Trace <file>` | Scrolls, flings and pinches the strip with simulated fingers, which go a trackpad's way (Windows can't simulate a trackpad). No mouse. |
| `trace.py <file>` | Reads that trace: uneven steps while scrolling, frames drawn in the wrong place while pinching. |
| `makepages.py` | Makes pages the size and weight of real ones for `-Pages`. |
| `endsession.ps1` | Sends Comicly what Windows sends at shutdown, then ends it. |

Pitfalls: the computer-use tool drops Ctrl/Shift on clicks and the wheel, and has no key names for
plus/minus. In PowerShell, `$h` and `$H` are the same variable. Never type tracker passwords; the
owner signs in to the test accounts.
`COMICLY_INPUT_LOG=1` writes `input.log` to the data folder: `STRIP` (frames, missed refreshes), `REST` (is WinUI's
layer where the drawn page is), `WHEEL` / `SMOOTH` (did the wheel ease, or did WinUI scroll).
