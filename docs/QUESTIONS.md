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
| 6 | Android compile/target SDK is 37 (AndroidX 2026.12 requires compileSdk 37). Robolectric tests run on SDK 35. | 37 | android | 2026-12-15 |
| 7 | "Source code on GitHub" in About links to `github.com/ntxetyee/comicly`. Keep, or a future org URL? | Current repo URL | android | 2026-12-15 |
| 8 | Settings root shows "No preferred tracker" (not the AniList card from the mockup) until trackers land in M3. | Not-connected card → Tracking "Coming in M3" | android | 2026-12-15 |
| 9 | iPad sidebar: design shows folders nested under Library. SwiftUI's sidebar can't nest tabs under a tab, so iOS shows "Library" (= All) followed by a "Folders" section with each folder. OK? | Library = All, then a Folders section | iOS | 2026-12-15 |
| 10 | L12 mock shows no folder pills on an empty library, but M0 asks for the folder row from `core.folders()`. iOS shows the pill row above the empty state on iPhone. Hide it while the library is empty? | Show the pill row | iOS | 2026-12-15 |
| 11 | Repository URL in About: `https://github.com/ntxetyee/comicly` (private for now). Donate opens a "Coming" page until #2 is decided. | As stated | iOS | 2026-12-15 |
