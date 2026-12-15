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
| 6 | Android `targetSdk`/`compileSdk` is 36 (Android 16). API 37 platforms exist on the CI image; bump once AGP/robolectric support is confirmed? | 36 | android | 2026-12-15 |
| 7 | "Source code on GitHub" in About links to `github.com/ntxetyee/comicly`. Keep, or a future org URL? | Current repo URL | android | 2026-12-15 |
| 8 | Settings root shows "No preferred tracker" (not the AniList card from the mockup) until trackers land in M3. | Not-connected card → Tracking "Coming in M3" | android | 2026-12-15 |
