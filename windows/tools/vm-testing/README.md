# Test helpers for driving the Windows app on a test machine

Small PowerShell scripts used by Claude sessions to test builds in `C:\comicly-test\` with computer use
and UI Automation. Run them with `powershell -NoProfile -ExecutionPolicy Bypass -File <script>`.

| Script | What it does |
|---|---|
| `republish.ps1` | Closes Comicly, clears `C:\comicly-test`, publishes the current x64 Release build there. |
| `launch.ps1 -Data <name> [-Demo]` | Starts the test build with its own data folder (`$env:COMICLY_TEST_DATA\<name>`, default `%LOCALAPPDATA%\comicly-test-data\<name>`), optionally with demo sources, and moves it to 0,0 at 1368×1030. |
| `size.ps1 -W -H [-X -Y]` | Resizes the window in effective pixels (e.g. `-W 640 -H 1000` for a portrait window). |
| `rect.ps1` | Prints the window rect and the screen's work area. |
| `invoke.ps1 -Id <AutomationId>` | Invokes a button through UI Automation (for buttons where clicks don't land). |
| `ctrlkey.ps1 -Vk <code> [-Times n]` | Sends Ctrl + a virtual key (0x6B plus, 0x6D minus, 0x30 zero). |
| `modclick.ps1 -X -Y [-Mod ctrl\|shift]` | Ctrl/Shift-click at screenshot coordinates (1456-wide frame on a 1920 screen). |
| `endsession.ps1` | Sends Comicly what Windows sends at shutdown, then ends it. |

Pitfalls: the computer-use tool drops Ctrl/Shift on clicks and the wheel, and has no key names for
plus/minus. In PowerShell, `$h` and `$H` are the same variable. Never type tracker passwords; the
owner signs in to the test accounts.
