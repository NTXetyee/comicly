// Chapter 11 (Delivery plan)
module.exports = (P, num) => {
  const pages = [];
  pages.push(P.opener(num, 'Delivery plan', 'How four Claude sessions turn this document into three apps: who owns what, in which order, and how we know a milestone is done.', 'Delivery'));
  const ms = [
    ['M0', 'Foundations', 'Monorepo, CI on GitHub machines for all three platforms, Rust core skeleton with UniFFI bindings building into each app, empty shells with navigation and themes.', 'Every app launches on CI-built artifacts; tabs / rail / pane match chapters 8–10.'],
    ['M1', 'Library & sources', 'SQLite schema, WASM runtime with Comix (comix.st), source lists, onboarding (welcome + sources), Browse, source pages, search, title page, add to library, folders, Library grid/list, History.', 'Find a title on Comix, add it, see it in the Library on all three platforms.'],
    ['M2', 'Reader & downloads', 'Paged / vertical / strip readers, reader settings, page overview, downloads (CBZ), Updates feed, download queue.', 'Read a full chapter online and offline; progress and history saved.'],
    ['M3', 'Tracker sync', 'All six trackers, sign-in, preferred two-way sync with conflict rules, matching, Sync center, Link title, manual trackers, onboarding tracker steps.', 'Sync test plan passes against real AniList and MAL test accounts.'],
    ['M4', 'Upscaling', 'Capability probe, animevideov3 on NPU/GPU per platform, Anime4K shaders, live look-ahead, compare view, Download upscaled, cache.', 'Upscaling works on at least one NPU device and one GPU-only device per platform.'],
    ['M5', 'Polish & 1.0', 'Backups and imports, accessibility pass, performance budgets, iPad/tablet/compact layouts reviewed against this document, release workflow.', 'Friends-and-us beta: sideloaded builds on GitHub Releases.'],
  ];
  pages.push(P.page('Delivery', 'Milestones', `
    <div class="kicker">${num}.1 · Milestones</div>
    <h2>Six milestones, all platforms in step</h2>
    <table class="tbl" style="margin-top:8px"><tr><th style="width:60px">#</th><th style="width:170px">Milestone</th><th>Scope</th><th style="width:380px">Done when</th></tr>${ms.map(r => `<tr><td><span class="pill v1">${r[0]}</span></td><td><b>${r[1]}</b></td><td>${r[2]}</td><td>${r[3]}</td></tr>`).join('')}</table>
    <p class="note" style="margin-top:10px">No dates on purpose: this is a side project. The orchestrator reports progress per milestone in this chat.</p>`));
  pages.push(P.page('Delivery', 'Sessions', `
    <div class="kicker">${num}.2 · Sessions & workflow</div>
    <h2>One orchestrator, three platform sessions</h2>
    <div class="cols c4" style="gap:18px;margin-top:10px">
      <div class="box lime"><h3>Orchestrator (this chat)</h3><ul><li>Owns <code>core/</code>, CI and this document</li><li>Writes the task list per milestone</li><li>Reviews and merges platform branches</li><li>Checks on sessions and reports to you</li></ul></div>
      <div class="box"><h3>iOS session</h3><ul><li>Owns <code>ios/</code></li><li>SwiftUI app for iPhone + iPad</li><li>Core ML / Metal upscaler</li><li>Branch <code>ios/*</code></li></ul></div>
      <div class="box"><h3>Android session</h3><ul><li>Owns <code>android/</code></li><li>Compose app for phone + tablet</li><li>LiteRT / Vulkan upscaler</li><li>Branch <code>android/*</code></li></ul></div>
      <div class="box"><h3>Windows session</h3><ul><li>Owns <code>windows/</code></li><li>WinUI 3 app, desktop + compact</li><li>Windows ML / D3D upscaler</li><li>Branch <code>windows/*</code></li></ul></div>
    </div>
    <div class="cols c2" style="margin-top:18px;gap:30px">
      <div class="box"><h3>Definition of done (every screen)</h3><ul><li>Matches its mockup ID in chapters 8–10 (layout, content, states)</li><li>Works in dark, light and true black; large text; screen reader</li><li>Data comes from the core — no logic duplicated in UI code</li><li>Unit tests for view models; UI test for the main path</li><li>CI green on the platform workflow</li></ul></div>
      <div class="box"><h3>How the sessions talk</h3><ul><li>Each platform session gets this PDF, the milestone task list and the core API docs</li><li>Questions about shared behaviour come to the orchestrator, never decided per platform</li><li>Core API changes: orchestrator first, then a note to all three sessions</li><li>You only talk to this chat; I pass decisions on</li></ul></div>
    </div>`));
  pages.push(P.page('Delivery', 'Open questions', `
    <div class="kicker">${num}.3 · Open questions & risks</div>
    <h2>Things we decide later</h2>
    <div class="cols c2" style="gap:30px;margin-top:8px">
      <table class="tbl sm"><tr><th style="width:200px">Open question</th><th>Current default</th></tr>
        <tr><td><b>Store edition</b></td><td>Not now. If we do it: no sources on install, or MangaDex only.</td></tr>
        <tr><td><b>Donation platform</b></td><td>GitHub Sponsors and/or Ko-fi link in Settings › About.</td></tr>
        <tr><td><b>Cross-device sync</b></td><td>Each device for now; tracker covers progress. Later: iCloud / file-based sync of settings and source links.</td></tr>
        <tr><td><b>Real app icon & brand</b></td><td>Decided 2026-12-29: the current icon is the real one.</td></tr>
        <tr><td><b>Public repo</b></td><td>Private until it works for you and friends, then GPL-3.0 public.</td></tr>
        <tr><td><b>macOS</b></td><td>After 1.0, reusing the SwiftUI app (iPad layout as the base).</td></tr>
      </table>
      <table class="tbl sm"><tr><th style="width:200px">Risk</th><th>Mitigation</th></tr>
        <tr><td><b>Source sites change or block</b></td><td>Sources update independently of the app through source lists.</td></tr>
        <tr><td><b>WASM interpreter speed on iOS</b></td><td>wasmi is fast enough for parsing; heavy work (images) happens in host functions.</td></tr>
        <tr><td><b>NPU support varies</b></td><td>GPU fallback everywhere; capability probe; upscaling is optional.</td></tr>
        <tr><td><b>Tracker API limits / changes</b></td><td>Rate limiter per tracker, queued writes, incremental pulls; clients isolated in core::sync.</td></tr>
        <tr><td><b>MangaBaka & MangaDex auth</b></td><td>Re-check write APIs and OAuth for public clients when M3 starts.</td></tr>
        <tr><td><b>Sideloading friction</b></td><td>AltStore/SideStore source JSON, Obtainium-friendly APK releases, unpackaged Windows zip.</td></tr>
      </table>
    </div>
    <div class="box lime" style="margin-top:22px"><h3>Next step</h3><p>When you approve this document: I create the <code>comicly</code> repository with this design folder, set up M0, and start the iOS, Android and Windows sessions with their milestone tasks.</p></div>`));
  return pages;
};
