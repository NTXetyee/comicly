"""Builds the website into site/_site: every page as plain HTML and as Markdown from the same text.

  pip install markdown==3.11.3 && python site/build.py
  SITE_URL=https://example.org/ python site/build.py     (another address)
"""
import html, json, os, pathlib, re, shutil
import markdown

HERE = pathlib.Path(__file__).parent
OUT = HERE / "_site"
URL = os.environ.get("SITE_URL", "https://ntxetyee.github.io/comicly/")
REPO = "https://github.com/NTXetyee/comicly"
VERSION, UPDATED = "2.0", "2026-12-31"
RELEASE = f"{REPO}/releases/tag/windows-v{VERSION}"
SETUP = f"{REPO}/releases/download/windows-v{VERSION}/Comicly-Setup-v{VERSION}-x64.exe"
INDEXNOW = "4f1c9a7be2d84c06a35d7e90b1f6c823"

T = {
    "en": dict(h1="Read manga on Windows, the way it should feel.",
        lead="Comicly is a free, open source reader for manga, manhwa and webtoons. A real Windows app, not a website in a window.",
        get="Download for Windows", code="Source code", note=f"Version {VERSION} · Windows 10 and 11 · 66 MB · also on Android · iPhone in early testing",
        alt="Comicly's library in the dark theme, with comic covers in a grid",
        up="Soft pages, made sharp.", upp="Upscaling runs on your own graphics card, so no page leaves your PC. Drag to compare.",
        a="Original", b="Upscaled 2×", drag="Compare the original with the upscaled page",
        st="One long, smooth strip.", stp="Webtoons scroll as one long page, and upscaling works in the background while you read.",
        vid="Scrolling through a comic in Comicly's long strip mode",
        nav=[("Compare", "manga-reader-for-windows/"), ("Open CBZ files", "open-cbz-windows/"), ("Türkçe", "tr/")]),
    "tr": dict(h1="Windows'ta manga okumanın en rahat hâli.",
        lead="Comicly; manga, manhwa ve webtoon için ücretsiz, açık kaynaklı bir okuyucu. Pencereye konmuş bir site değil, gerçek bir Windows uygulaması.",
        get="Windows için indir", code="Kaynak kod", note=f"Sürüm {VERSION} · Windows 10 ve 11 · 66 MB · Android için de var · iPhone erken testte",
        alt="Comicly'nin koyu temadaki kitaplığı, kapaklar yan yana",
        up="Bulanık sayfalar netleşir.", upp="Netleştirme kendi ekran kartında çalışır, hiçbir sayfa bilgisayarından çıkmaz. Karşılaştırmak için sürükle.",
        a="Orijinal", b="2× netleştirilmiş", drag="Orijinal sayfayı netleştirilmiş sayfayla karşılaştır",
        st="Tek, uzun ve akıcı bir şerit.", stp="Webtoonlar tek uzun sayfa gibi kayar. Sen okurken netleştirme arka planda çalışır.",
        vid="Comicly'nin uzun şerit modunda bir çizgi romanı kaydırma",
        nav=[("English", "")]),
}
CREDIT = {"en": 'Comic in the pictures: <a href="https://www.peppercarrot.com">Pepper&amp;Carrot</a> by David Revoy, <a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a>, cropped and upscaled in the comparison.',
          "tr": 'Resimlerdeki çizgi roman: David Revoy\'dan <a href="https://www.peppercarrot.com">Pepper&amp;Carrot</a>, <a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a>. Karşılaştırmada kırpıldı ve netleştirildi.'}


def read(name):
    head, body = (HERE / "content" / f"{name}.md").read_text(encoding="utf8").split("\n---\n", 1)
    return {**{k: v.strip() for k, v in (l.split(":", 1) for l in head.splitlines())}, "body": body.strip()}


def render(p, pages):
    t, e = T[p["lang"]], html.escape
    home = p["path"] in ("", "tr/")
    up = "../" * p["path"].count("/")
    body = markdown.markdown(p["body"], extensions=["tables", "toc"])
    body = re.sub(r"<table>.*?</table>", lambda m: f'<div class="tab{" wide" if m[0].count("<th>") + m[0].count("<th ") > 3 else ""}">{m[0]}</div>', body, flags=re.S)
    hero = f"""<section class="hero wrap"><h1>{e(t['h1'], False)}</h1><p>{e(t['lead'], False)}</p>
<div class="go"><a class="btn main" href="{SETUP}">{t['get']}</a><a class="btn" href="{REPO}">{t['code']}</a></div><small>{t['note']}</small></section>
<div class="wrap"><img class="shot" src="{up}library.webp" width="1782" height="1090" alt="{e(t['alt'])}" fetchpriority="high"></div>
<section class="show wrap"><h2>{t['up']}</h2><p>{t['upp']}</p>
<div class="cmp" id="cmp"><img src="{up}before.webp" width="1120" height="640" alt="{t['a']}" loading="lazy"><img src="{up}after.webp" width="1120" height="640" alt="{t['b']}" loading="lazy"><i></i><b>{t['a']}</b><b>{t['b']}</b>
<input type="range" min="0" max="100" value="50" step="0.5" aria-label="{e(t['drag'])}"></div></section>
<section class="show wrap"><h2>{t['st']}</h2><p>{t['stp']}</p>
<video class="shot" id="strip" src="{up}scroll.mp4" poster="{up}scroll.webp" width="1200" height="734" muted loop playsinline preload="none" aria-label="{e(t['vid'])}"></video></section>""" if home else ""
    ld = {"@context": "https://schema.org", "@type": "SoftwareApplication", "name": "Comicly", "url": URL, "applicationCategory": "Comic and manga reader",
          "operatingSystem": "Windows 10, Windows 11", "softwareVersion": VERSION, "datePublished": UPDATED, "downloadUrl": RELEASE, "license": "https://www.gnu.org/licenses/gpl-3.0.html",
          "isAccessibleForFree": True, "offers": {"@type": "Offer", "price": "0", "priceCurrency": "USD"}, "inLanguage": ["en", "tr"], "screenshot": URL + "library.webp",
          "sameAs": [REPO], "description": pages[0]["description"]} if home else \
         {"@context": "https://schema.org", "@type": "Article", "headline": p["title"], "dateModified": p.get("updated", UPDATED), "author": {"@type": "Organization", "name": "Comicly", "url": URL}}
    langs = "".join(f'<link rel="alternate" hreflang="{l}" href="{URL}{h}">' for l, h in (("en", ""), ("tr", "tr/"), ("x-default", ""))) if home else ""
    nav = "".join(f'<a class="opt" href="{up}{h or "./"}">{n}</a>' for n, h in t["nav"])
    script = """<script>{const c=document.getElementById('cmp'),r=c.querySelector('input');r.oninput=()=>c.style.setProperty('--x',r.value+'%');
const v=document.getElementById('strip');if(matchMedia('(prefers-reduced-motion:reduce)').matches)v.controls=true;else new IntersectionObserver(([x])=>x.isIntersecting?v.play().catch(()=>v.controls=true):v.pause(),{threshold:.3}).observe(v)}</script>""" if home else ""
    return f"""<!doctype html>
<html lang="{p['lang']}"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>{e(p['title'], False)}</title><meta name="description" content="{e(p['description'])}">
<link rel="canonical" href="{URL}{p['path']}">{langs}<link rel="alternate" type="text/markdown" href="{URL}{p['path']}index.md">
<meta property="og:title" content="{e(p['title'])}"><meta property="og:description" content="{e(p['description'])}"><meta property="og:type" content="website"><meta property="og:url" content="{URL}{p['path']}"><meta property="og:image" content="{URL}social.png"><meta name="twitter:card" content="summary_large_image">
<meta name="google-site-verification" content="ukqKgg6Bk9lo8NBbkC2a1TCOBwcgrL0W1IcKflQaxno"><meta name="theme-color" content="#0c0e09"><link rel="icon" href="{up}logo.png"><link rel="stylesheet" href="{up}style.css">
<script type="application/ld+json">{json.dumps(ld, ensure_ascii=False)}</script></head>
<body class="{'home' if home else 'page'}"><header><div class="wrap"><a class="brand" href="{up if p['lang'] == 'en' else ''}./"><img src="{up}logo.png" width="30" height="30" alt="">Comicly</a>{nav}<a href="{REPO}">GitHub</a></div></header>
<main>{hero}<article class="text wrap">{body}</article></main>
<footer><div class="wrap"><a href="{REPO}">GitHub</a><a href="{REPO}/issues">{'Report a problem' if p['lang'] == 'en' else 'Sorun bildir'}</a><a href="{up}manga-reader-for-windows/">{'Readers compared' if p['lang'] == 'en' else 'Okuyucu karşılaştırması (İngilizce)'}</a><a href="{up}privacy/">{'Privacy' if p['lang'] == 'en' else 'Gizlilik (İngilizce)'}</a><a href="{up}{'tr/' if p['lang'] == 'en' else './'}">{'Türkçe' if p['lang'] == 'en' else 'English'}</a><a href="index.md">Markdown</a>{f'<p>{CREDIT[p["lang"]]}</p>' if home else ''}</div></footer>{script}</body></html>
"""


def plain(p):
    """The Markdown twin, with full links so it can be read on its own."""
    base = URL + p["path"]
    body = p["body"].replace("](../)", f"]({URL})").replace("](manga-reader-for-windows/)", f"]({URL}manga-reader-for-windows/)").replace("](privacy/)", f"]({URL}privacy/)")
    head = "" if body.startswith("# ") else f"# {p['title']}\n\n"
    return f"{head}{body}\n\n---\nPage: {base}\nUpdated: {p.get('updated', UPDATED)}\n"


def main():
    shutil.rmtree(OUT, ignore_errors=True)
    shutil.copytree(HERE / "static", OUT)
    pages = [read(n) for n in ("index", "compare", "open", "tr", "privacy")]
    for p in pages:
        d = OUT / p["path"]
        d.mkdir(parents=True, exist_ok=True)
        (d / "index.html").write_text(render(p, pages), encoding="utf8", newline="\n")
        (d / "index.md").write_text(plain(p), encoding="utf8", newline="\n")
    lines = "\n".join(f"- [{p['title']}]({URL}{p['path']}index.md): {p['description']}" for p in pages)
    (OUT / "llms.txt").write_text(f"# Comicly\n\n> {pages[0]['description']}\n\nNot related to comicly.app, which is an AI comic generator.\n\n## Pages\n\n{lines}\n\n## Project\n\n- [Source code]({REPO})\n- [Download, version {VERSION}]({RELEASE})\n", encoding="utf8", newline="\n")
    (OUT / "robots.txt").write_text(f"User-agent: *\nAllow: /\n\nSitemap: {URL}sitemap.xml\n", newline="\n")
    (OUT / "sitemap.xml").write_text('<?xml version="1.0" encoding="UTF-8"?>\n<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">\n' + "".join(f"<url><loc>{URL}{p['path']}</loc><lastmod>{p.get('updated', UPDATED)}</lastmod></url>\n" for p in pages) + "</urlset>\n", newline="\n")
    (OUT / f"{INDEXNOW}.txt").write_text(INDEXNOW)


main()
