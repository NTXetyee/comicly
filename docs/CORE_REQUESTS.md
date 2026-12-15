# Core API requests

Platform sessions: add what you need from `core/` here instead of editing the core.
The orchestrator implements it, regenerates bindings and replies inline.

| # | Platform | Request | Status |
|---|---|---|---|
| 1 | Windows | `core/comicly-core/uniffi.toml` `[bindings.csharp]`: add `access_modifier = "public"`. uniffi-bindgen-cs generates `internal` types by default, so `windows/Core` uses `InternalsVisibleTo` for now. | Open |
