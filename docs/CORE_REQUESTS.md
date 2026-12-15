# Core API requests

Platform sessions: add what you need from `core/` here instead of editing the core.
The orchestrator implements it, regenerates bindings and replies inline.

| # | Platform | Request | Status |
|---|---|---|---|
| 1 | iOS | `AppSettings` fields for T2/T3 rows drawn in the design: `grid_columns_landscape`, `cover_title` (on cover / below / hidden), library badges (unread, downloaded, tracker status, upscaled), `default_folder_id` (null = ask), `show_all_folder`, `tap_on_cover`, `resume_button`, library-refresh options. iOS shows them disabled until then. | open |
| 2 | iOS | Incognito mode flag (T1): `AppSettings.incognito: bool`, honoured by history and sync in the core. | open |
| 3 | iOS | `reorder_folders(ids: [i64])` for custom folders (L6 drag handles). | open |
