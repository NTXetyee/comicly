# Comicly design document

The design document is generated from code: every screen is an HTML mockup built from three
component kits (`src/kits/ios.js`, `md.js`, `win.js`) and printed to a vector PDF with Chromium.

```
design/
├─ src/
│  ├─ kits/       iOS (Liquid Glass), Material 3 Expressive, WinUI 3 component kits
│  ├─ screens/    60 screens (O, L, B, S, H, M, R, T), each rendered for 6 form factors
│  ├─ doc/        written chapters (product, sync, sources, upscaling, design system, architecture, delivery)
│  ├─ css/        kit styles + document styles
│  └─ build.js    assembles pages, TOC and bookmarks
└─ tools/         contact sheets, single-screen tests, PDF post-processing
```

## Build

Needs Node 20+, Playwright with Chromium, and Python 3 with `pypdf`.

```bash
npm ci
npm run build        # → Comicly-Design-Document.pdf
```

`node tools/sheet.js <ff> <from> <to> <zoom> <perRow> <out.png>` renders a contact sheet of screens
for one form factor (`iphone`, `ipad`, `aphone`, `atab`, `win`, `winc`).

All covers, pages and titles in the mockups are fictional and generated in `src/data.js`.
