# Core API requests

Platform sessions: add what you need from `core/` here instead of editing the core.
The orchestrator implements it, regenerates bindings and replies inline.

| # | Platform | Request | Status |
|---|---|---|---|
| 1 | Android | `AppSettings`: add `grid_columns_landscape` (T2 "Covers per row (landscape)") and a cover-title position enum (On cover / Below / Hidden). Android shows them disabled until then. | open |
| 2 | Android | Library settings for T3: default folder for new titles, show "All" folder, badge toggles (unread, downloaded, tracker status, upscaled), tap-on-cover action, resume button, library refresh options. Android shows them disabled with mockup defaults. | open |
| 3 | Android | `Folder` for the "All" pseudo-folder: either a `library_count()` or a total in `folders()`, so the "All" tab can show a count like the others. | open |
| 4 | Android | `core/scripts/build-android.sh` fails on Linux: `LIB=$(ls target/$PROFILE/libcomicly_core.{so,dylib} 2>/dev/null \| head -1)` exits 2 under `set -o pipefail` when no `.dylib` exists. Suggest `LIB=$(ls … 2>/dev/null \| head -1 \|\| true)` or picking by `uname`. android.yml runs the same steps inline until then. | open |
