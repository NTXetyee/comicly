// Chapters 3 (Tracker sync), 4 (Sources), 5 (Upscaling)
const { trackerLogo, sourceIcon } = require('../common');
const flow = (nodes) => `<div class="flow">${nodes.map((n, i) => `${i ? '<span class="fa">→</span>' : ''}<div class="fn ${n[2] ? 'k' : ''}"><b>${n[0]}</b>${n[1] || ''}</div>`).join('')}</div>`;
const lane = (label, nodes) => `<div class="lane"><span>${label}</span>${flow(nodes)}</div>`;
const T = (id) => `<span class="inl">${trackerLogo(id, 18)}</span>`;

module.exports = (P) => {
  const pages = [];
  // ---------------- Chapter 3: tracker sync
  pages.push(P.opener('3', 'Tracker sync', 'One preferred tracker, synced both ways. The heart of Comicly — and the part every platform must get exactly the same, so it lives in the shared core.', 'Tracker sync'));
  pages.push(P.page('Tracker sync', 'Model', `
    <div class="kicker">3.1 · Who owns what</div>
    <h2>The tracker owns the list. The device owns the reading.</h2>
    <div class="cols c2" style="margin-top:12px">
      <div class="box lime"><h3>Preferred tracker is the source of truth for</h3><ul><li>Which titles are on the list (library membership for tracker folders)</li><li>Status → which <b>tracker folder</b> a title is in</li><li>Progress (chapter number), score, start/finish dates</li><li>Re-reading state</li></ul></div>
      <div class="box"><h3>The device is the source of truth for</h3><ul><li>Which source each title reads from (source link)</li><li>Per-chapter read marks and exact page position</li><li>Custom folders, history, downloads, upscale cache</li><li>Reader settings and all app settings</li></ul><p class="note">These stay on each device for now. Backups move them between devices.</p></div>
    </div>
    <div style="height:18px"></div>
    <h3>Sync triggers — and only these</h3>
    <table class="tbl"><tr><th style="width:240px">Trigger</th><th style="width:110px">Direction</th><th>What happens</th></tr>
      <tr><td><b>App opens / returns to foreground</b></td><td>Pull</td><td>Full list pull from the preferred tracker (incremental where the API allows: AniList <code>updatedAt</code>, MAL <code>updated_at</code> sort). Debounced: not again within 5 minutes.</td></tr>
      <tr><td><b>Library refresh</b></td><td>Pull</td><td>Pull-to-refresh / Refresh button / F5: same full pull, then source chapter updates for library titles.</td></tr>
      <tr><td><b>Title page opens</b></td><td>Pull</td><td>Fetch just this entry (status, progress, score, dates) and apply the conflict rules. Shown as the AniList chip on M1.</td></tr>
      <tr><td><b>Chapter finished</b></td><td>Push</td><td>When a chapter is marked read (last page reached, or marked by hand), push the new highest chapter number. Debounced 3 s and coalesced.</td></tr>
      <tr><td><b>Title added / moved / edited</b></td><td>Push</td><td>Adding to library creates the list entry with the chosen status; moving between tracker folders changes status; score/date edits push.</td></tr>
      <tr><td><b>Title removed</b></td><td>Push (opt-in)</td><td>Only if the user picks “Remove here and on AniList” in M11. Default removal never touches the tracker.</td></tr>
    </table>
    <p class="note" style="margin-top:10px">No background timer. Offline pushes wait in the sync queue (Settings › Advanced) and go out on the next trigger. Incognito mode pauses both history and pushes.</p>`));
  pages.push(P.page('Tracker sync', 'Conflict rules', `
    <div class="kicker">3.2 · Conflict rules</div>
    <h2>When Comicly and the tracker disagree</h2>
    <table class="tbl" style="margin-top:8px"><tr><th style="width:330px">Situation</th><th style="width:300px">Rule</th><th>Notes</th></tr>
      <tr><td><b>Tracker progress ≠ local progress</b></td><td>Keep the higher chapter</td><td>If the tracker is higher: mark local chapters ≤ that number read. If local is higher: push it. Logged in Sync center (“kept at Ch. 418”).</td></tr>
      <tr><td><b>Progress lowered on tracker</b></td><td>Follow the tracker</td><td>Detected when the remote value drops below the last value Comicly pushed or pulled (stored as <code>last_synced_progress</code>). Treated as a re-read: local read marks above it are cleared, history is kept.</td></tr>
      <tr><td><b>Status changed on tracker</b></td><td>Follow the tracker</td><td>Title moves to the matching tracker folder. Custom folders are untouched.</td></tr>
      <tr><td><b>Status changed locally</b> (moved between tracker folders)</td><td>Push</td><td>Moving to Completed also sets finish date if empty.</td></tr>
      <tr><td><b>Removed on tracker</b></td><td>Keep here and flag</td><td>Red flag badge + Sync center item: “Keep (stop tracking)” or “Remove from library”.</td></tr>
      <tr><td><b>Added on tracker</b></td><td>Add to library</td><td>Into the tracker folder for its status, then matched to a source (3.4). Unsure matches stay <b>Unlinked</b>.</td></tr>
      <tr><td><b>Score / dates differ</b></td><td>Last writer wins</td><td>Compared with the remote <code>updatedAt</code> and the local edit time.</td></tr>
      <tr><td><b>Decimal chapters (12.5), volumes only, oneshots</b></td><td>Floor to whole chapters</td><td>Progress = highest whole chapter fully read. Volume-only sources push volumes where the tracker supports it (MAL, MangaUpdates, Kitsu).</td></tr>
      <tr><td><b>Preferred tracker changed</b> (T13)</td><td>Full pull from the new one</td><td>Then the rules above apply. The old tracker becomes manual-only; nothing is deleted.</td></tr>
      <tr><td><b>Signed out / token expired</b></td><td>Queue and ask</td><td>Banner in Library: “Sign in to AniList again”. Queue is kept and replayed.</td></tr>
    </table>`));
  const st = (a) => a.map(x => `<td>${x}</td>`).join('');
  pages.push(P.page('Tracker sync', 'Trackers', `
    <div class="kicker">3.3 · Supported trackers</div>
    <h2>Six trackers, one mapping</h2>
    <table class="tbl sm" style="margin-top:6px"><tr><th style="width:170px">Folder (Comicly)</th><th>${T('anilist')} AniList</th><th>${T('mal')} MyAnimeList</th><th>${T('mangaupdates')} MangaUpdates</th><th>${T('kitsu')} Kitsu</th><th>${T('mangabaka')} MangaBaka</th><th>${T('mangadex')} MangaDex</th></tr>
      <tr><td><b>Reading</b></td>${st(['CURRENT', 'reading', 'Reading list (0)', 'current', 'reading', 'reading'])}</tr>
      <tr><td><b>Plan to Read</b></td>${st(['PLANNING', 'plan_to_read', 'Wish list (1)', 'planned', 'plan_to_read · considering*', 'plan_to_read'])}</tr>
      <tr><td><b>Completed</b></td>${st(['COMPLETED', 'completed', 'Complete list (2)', 'completed', 'completed', 'completed'])}</tr>
      <tr><td><b>On Hold</b></td>${st(['PAUSED', 'on_hold', 'On hold list (4)', 'on_hold', 'paused', 'on_hold'])}</tr>
      <tr><td><b>Dropped</b></td>${st(['DROPPED', 'dropped', 'Unfinished list (3)', 'dropped', 'dropped', 'dropped'])}</tr>
      <tr><td><b>Rereading</b></td>${st(['REPEATING', 'reading + is_rereading', 'Reading', 'current + reconsuming', 'rereading', 're_reading'])}</tr>
      <tr><td><b>Progress</b></td>${st(['progress, progressVolumes', 'num_chapters_read, num_volumes_read', 'chapter, volume', 'progress, volumesOwned', 'progress chapter', 'chapter read markers'])}</tr>
      <tr><td><b>Score</b></td>${st(['user’s format (100 / 10.0 / 10 / 5 / 3)', '0–10', '0–10 (rating)', 'ratingTwenty (2–20)', 'per API', '1–10'])}</tr>
      <tr><td><b>Sign-in</b></td>${st(['OAuth 2 (browser)', 'OAuth 2 + PKCE', 'Username + password → session token', 'OAuth 2 password grant', 'OAuth 2 (browser)', 'Personal API client (username, password, client ID, secret)'])}</tr>
      <tr><td><b>API</b></td>${st(['GraphQL · ~90 req/min', 'REST v2', 'REST v1', 'JSON:API', 'REST (api.mangabaka.org)', 'REST v5'])}</tr>
    </table>
    <div class="cols c3" style="margin-top:16px;gap:20px">
      <div class="box"><h3>Original status is kept</h3><p>Each tracker link stores the exact remote status. A lossy mapping (*MangaBaka “considering” → Plan to Read) is never written back unless the user changes the status.</p></div>
      <div class="box"><h3>Other trackers are manual</h3><p>Connected secondary trackers are only changed from the Tracking sheet (M6–M8). Comicly shows how far behind they are, prefills the edit form, and sends nothing until Save.</p></div>
      <div class="box"><h3>Verify before building</h3><p>MangaBaka write endpoints and MangaDex OAuth for public clients must be re-checked when implementing; the Aidoku trackers for both are a working reference.</p></div>
    </div>`));
  pages.push(P.page('Tracker sync', 'Matching', `
    <div class="kicker">3.4 · Matching a tracker title to a source</div>
    <h2>Preferred source first, then everyone else</h2>
    <div style="height:8px"></div>
    ${lane('Inputs', [['Tracker entry', 'main title, alt titles, authors, year, type, chapter count'], ['Cross-IDs', 'MangaBaka / MangaUpdates / AniList external links (e.g. MangaDex ID)'], ['Installed sources', 'in the user’s order, preferred first']])}
    ${lane('Steps', [['1 · Direct ID', 'if a cross-ID points at an installed source → link', true], ['2 · Preferred source', 'search each title variant'], ['3 · Score', 'title similarity, alt-title hit, author, year, type, chapter count'], ['4 · Other sources', 'only if no confident match'], ['5 · Decide', '≥ 0.90 and 0.08 ahead → link; else Unlinked', true]])}
    <div class="cols c2" style="margin-top:14px">
      <div class="box"><h3>Scoring (0–1)</h3><table class="tbl sm"><tr><th>Signal</th><th>Weight</th></tr><tr><td>Normalised title similarity (best of main/alt; token-sort ratio)</td><td>0.55</td></tr><tr><td>Author / artist overlap</td><td>0.15</td></tr><tr><td>Year within ±1</td><td>0.10</td></tr><tr><td>Type agrees (manga / manhwa / manhua / webtoon)</td><td>0.10</td></tr><tr><td>Chapter count within 15 %</td><td>0.10</td></tr></table><p class="note" style="margin-top:8px">Normalisation: lowercase, strip punctuation and articles, unify romanisation (ou/ō/oo), remove “(Official)”, “[Webtoon]”.</p></div>
      <div class="box lime"><h3>Behaviour</h3><ul><li>Runs in the core with at most 2 concurrent source searches and per-source rate limits.</li><li>First sync shows live progress (O5); later syncs run quietly.</li><li>Unlinked titles: warning badge on the cover, listed in Sync center, resolved in L9.</li><li>A user’s manual link is never replaced automatically.</li><li>The preferred source is set in Settings › Tracking or a source’s settings (B4).</li></ul></div>
    </div>`));
  pages.push(P.page('Tracker sync', 'Sequences', `
    <div class="kicker">3.5 · Sequences</div>
    <h2>Read → push, and open → pull</h2>
    <div class="cols c2" style="margin-top:10px">
      <div class="box"><h3>Finishing a chapter</h3><ol style="padding-left:20px">${['Reader reports page 36/36 of Ch. 98 to the core (<code>reader_progress</code>).', 'Core marks Ch. 98 read, writes history, computes progress = 98.', 'Incognito? stop here.', 'Enqueue <code>SetProgress(anilist, 98)</code> in <code>sync_queue</code>; coalesce with older items.', 'Worker sends it (3 s debounce); on success stores <code>last_synced_progress = 98</code>.', 'Reader shows R5: “Sent to AniList · progress 98”, plus manual trackers that are now behind.', 'Offline / error: item stays queued with backoff (5 s → 30 s → 5 min) and replays on the next trigger.'].map(x => `<li>${x}</li>`).join('')}</ol></div>
      <div class="box"><h3>Opening a title page</h3><ol style="padding-left:20px">${['M1 renders immediately from the local database.', 'Core fetches the AniList entry for this title only.', 'Applies 3.2 rules: higher chapter wins; a lowered value is treated as a re-read; status → folder.', 'Emits <code>TitleChanged</code>; UI updates the tracker chip and read marks.', 'Fetches new chapters from the source in parallel.', 'If the entry vanished from AniList → flag it (removed on tracker).'].map(x => `<li>${x}</li>`).join('')}</ol>
      <h3>Library refresh / app open</h3><p>Same as above for the whole list (paged), then source updates for library titles with the “skip completed / not started” rules from Settings › Library.</p></div>
    </div>`));

  // ---------------- Chapter 4: sources
  pages.push(P.opener('4', 'Sources', 'Comicly ships empty. Sources are Aidoku-compatible WebAssembly modules from source lists the user adds — written once, run everywhere.', 'Sources'));
  pages.push(P.page('Sources', 'Runtime', `
    <div class="kicker">4.1 · Source runtime</div>
    <h2>One WASM runtime in the Rust core</h2>
    <div class="cols" style="grid-template-columns:1.25fr 1fr;gap:30px;margin-top:10px">
      <div>
        <p>Sources are packaged exactly like Aidoku’s current source format (<code>.aix</code> = zip with <code>main.wasm</code>, <code>source.json</code>, icon, optional <code>settings.json</code> and <code>filters.json</code>). The core loads them with <b>wasmi</b>, a pure-Rust interpreter: iOS doesn’t allow JIT for sideloaded apps, and one engine everywhere means identical behaviour on every platform.</p>
        <h3>Host functions the core provides</h3>
        <table class="tbl sm"><tr><th style="width:120px">Module</th><th>Implementation</th></tr>
          <tr><td><b>net</b></td><td>HTTP via the core’s client (rustls), per-source cookie jar shared with the platform web view, rate limiting, user-agent per source</td></tr>
          <tr><td><b>html</b></td><td>CSS-selector parsing (<code>scraper</code>), matching SwiftSoup semantics used by existing sources</td></tr>
          <tr><td><b>json / std</b></td><td><code>serde_json</code>, strings, dates, regex</td></tr>
          <tr><td><b>defaults</b></td><td>Per-source settings store (shown in B4)</td></tr>
          <tr><td><b>canvas / image</b></td><td>Image ops for descrambling page tiles</td></tr>
          <tr><td><b>js</b></td><td>Optional small JS evaluator (QuickJS via <code>rquickjs</code>) for sources that need it</td></tr>
        </table>
        <p class="note" style="margin-top:8px">Goal: an Aidoku source runs unchanged. Compatibility is checked against a set of real sources in CI (fixtures recorded with HTTP replays).</p>
      </div>
      <div>
        <div class="box lime"><h3>Source lists</h3><p>A list is a URL to <code>index.min.json</code> (Aidoku format). Comicly ships with no lists and links to none: the user adds a list URL or installs a source file themselves (owner decision 21).</p></div><div style="height:14px"></div>
        <div class="box"><h3>Install, update, trust</h3><ul><li>Install shows name, language, version, hosts it talks to, and 18+ flag.</li><li>Updates appear in Browse (B1) and are one tap.</li><li>Sources can only reach the network through the host — no file system, no other apps.</li><li>Adult sources are hidden unless enabled in Settings › Source Lists.</li></ul></div><div style="height:14px"></div>
        <div class="box"><h3>Browser checks</h3><p>On a Cloudflare-style challenge the core asks the UI to open B6 (WKWebView / Android WebView / WebView2). Cookies flow back to the source’s jar and the request retries automatically.</p></div>
      </div>
    </div>`));

  // ---------------- Chapter 5: upscaling
  pages.push(P.opener('5', 'Upscaling', 'Sharper pages on the device’s own hardware — GPU first, then NPU, and the CPU (slowly, with a warning) when neither can. Off by default, one tap away.', 'Upscaling'));
  pages.push(P.page('Upscaling', 'Models & hardware', `
    <div class="kicker">5.1 · Models and accelerators</div>
    <h2>Two models, three platforms</h2>
    <div class="cols c2" style="margin-top:8px">
      <div class="box lime"><h3>animevideov3 (default)</h3><p>Real-ESRGAN AnimeVideo v3 (SRVGGNetCompact, ~2.4 MB, BSD-3-Clause). Small, fast, good line-art cleanup. Converted per platform: Core ML <code>.mlpackage</code>, LiteRT <code>.tflite</code> (FP16 / INT8), ONNX for Windows ML. Runs on the <b>NPU</b>, else the <b>GPU</b>.</p></div>
      <div class="box"><h3>Anime4K</h3><p>Shader-based upscaler (MIT). Ported to Metal (iOS), Vulkan compute (Android) and HLSL compute via Direct3D (Windows). <b>GPU only</b> — the fastest option, lighter cleanup. Offered as an alternative per title and in R7 (“Upscale again with Anime4K”).</p></div>
    </div>
    <table class="tbl" style="margin-top:16px"><tr><th style="width:150px">Platform</th><th>GPU path (used first)</th><th>NPU fallback</th><th>Anime4K</th><th>Otherwise</th></tr>
      <tr><td><b>iOS / iPadOS</b></td><td>Core ML <code>.cpuAndGPU</code> / MPSGraph</td><td>Core ML, <code>computeUnits = .cpuAndNeuralEngine</code> (Apple Neural Engine)</td><td>Metal compute</td><td>Core ML <code>.cpuOnly</code></td></tr>
      <tr><td><b>Android</b></td><td>LiteRT GPU delegate (OpenCL / OpenGL ES)</td><td>LiteRT with NPU acceleration (Qualcomm QNN, MediaTek NeuroPilot, Google Tensor) where the device supports it</td><td>Vulkan compute</td><td>LiteRT CPU (XNNPACK)</td></tr>
      <tr><td><b>Windows</b></td><td>DirectML GPU provider (Windows 10+)</td><td>Windows ML (ONNX Runtime) with the NPU execution provider (QNN · OpenVINO · Vitis AI), Windows 11 24H2+</td><td>D3D11/12 compute (HLSL)</td><td>ONNX Runtime CPU</td></tr>
    </table>
    <div class="cols c3" style="margin-top:16px;gap:20px">
      <div class="box"><h3>Capability probe</h3><p>On first launch and after updates: try the GPU, then the NPU, on a 256×256 test tile, and the CPU only when neither is fast enough. Cache the result and the measured time per tile; show it in T5 and O6.</p></div>
      <div class="box"><h3>Slow devices, with a warning</h3><p>The budget (4× real time: 600 ms for a 1200×1700 page at 2×) is checked on a whole-page estimate: every tile through the model plus decoding, copying and saving the page, measured by the probe. The GPU, then the NPU, is used when within it. When neither is, the CPU is tried too and animevideov3 runs on the fastest device that works (owner, 2026-12-18), still off by default, and T5, O6, R3 and “Download upscaled” say it is slow with this device’s estimated time a page; only the CPU with no working GPU or NPU adds that there is none. Anime4K stays GPU only and within the budget.</p></div>
      <div class="box"><h3>Inference lives in native code</h3><p>The Rust core schedules work and owns the cache; each platform implements one <code>Upscaler</code> interface with its accelerator API.</p></div>
    </div>`));
  pages.push(P.page('Upscaling', 'Pipeline', `
    <div class="kicker">5.2 · Pipeline</div>
    <h2>Live while reading, or baked into downloads</h2>
    <div style="height:6px"></div>
    ${lane('Live reading', [['Show original', 'page appears instantly'], ['Schedule', 'current page first, then 3 ahead', true], ['Tile', '256 px tiles, 16 px overlap (animevideov3)'], ['Infer', 'NPU → GPU'], ['Stitch & swap', '150 ms cross-fade', true], ['Cache', 'LRU on disk, 500 MB']])}
    ${lane('Download upscaled', [['Download', 'normal queue'], ['Bake', 'same pipeline, background', true], ['Write', 'WebP lossless in the chapter CBZ'], ['Replace', 'originals dropped after bake'], ['Badge', '“Upscaled 2×” on chapter']])}
    <div class="cols c3" style="margin-top:14px;gap:20px">
      <div class="box"><h3>Rules</h3><ul><li>Page jumps cancel queued work for pages no longer near.</li><li>Images taller than 4,000 px (long strips) are processed in segments.</li><li>2× is the only scale in v1 (UI keeps a selector for later).</li><li>Cache key: source, chapter, page, model, scale.</li></ul></div>
      <div class="box"><h3>Power</h3><ul><li>Baking pauses in Low Power / Battery Saver and at serious thermal state.</li><li>Optional “only while charging”.</li><li>Live upscaling stops after 10 failed tiles and shows a chip state.</li></ul></div>
      <div class="box lime"><h3>Where users see it</h3><ul><li>Upscale chip in reader (R1, R2)</li><li>Per-title toggle + model (R3, M1 quick action)</li><li>Hold page / compare view (R8)</li><li>“Download upscaled” (L4, M3, M4)</li><li>Settings › Upscaling (T5)</li></ul></div>
    </div>
    <p class="note" style="margin-top:12px">Performance target, to be measured on real devices: one 1200×1700 page at 2× within ~150 ms on recent NPUs, and never block a page turn.</p>`));
  return pages;
};
