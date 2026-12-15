# Open questions for the owner

Sessions don't block on these. Each has the default we're using until you decide.
Format: question · default in use · who asked · date.

| # | Question | Default in use | From | Date |
|---|---|---|---|---|
| 1 | Store edition (App Store / Play Store): none, empty, or MangaDex-only? | Not now; sideload only | design doc | 2026-12-15 |
| 2 | Donation platform | GitHub Sponsors link placeholder in About | design doc | 2026-12-15 |
| 3 | iOS signing for test builds: do you have a paid Apple developer account, or do we ship an unsigned .ipa for AltStore/SideStore to sign? | Unsigned .ipa from CI | orchestrator | 2026-12-15 |
| 4 | Android release signing: OK for me to generate a keystore and store it as a repo secret? Until then CI builds are signed with a debug key (fine for testing, can't upgrade to a later release-signed build without reinstall). | Debug-signed APK | orchestrator | 2026-12-15 |
| 5 | Windows: MSIX needs a signing certificate to install. OK to use a self-signed test cert (you install it once), or prefer the unpackaged zip only? | Unpackaged zip + self-signed MSIX | orchestrator | 2026-12-15 |
| 6 | Windows: the L12 mockup shows no folders under Library, but the core always seeds the six tracker folders. Show them before a tracker is connected? | Shown (All + 6 tracker folders + custom), as `core.folders()` returns them | windows | 2026-12-15 |
| 7 | Windows: "Covers per row (portrait)" is a phone setting; the Windows mock (6.4) says cover size Small/Medium/Large. Keep both on Windows? | T2 shows the core's columns setting (works) plus a disabled "Cover size" row for M1 | windows | 2026-12-15 |
| 8 | Windows: Incognito mode and Donate on T1 have no milestone. | Incognito → "Coming in M3" (needs history + sync); Donate opens About, whose Donate row says "Coming in a later version" | windows | 2026-12-15 |
| 9 | Windows: Windows App SDK 2.7.2 (latest stable) + .NET 10 LTS, minimum Windows 10 1809. MSIX skipped for M0 (unpackaged zip only, see #5). | As stated | windows | 2026-12-15 |
