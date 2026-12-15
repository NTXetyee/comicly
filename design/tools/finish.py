# Add bookmarks + metadata, merge identical objects: python3 tools/finish.py <in.pdf> <outline.json> <out.pdf>
import json, sys
from pypdf import PdfReader, PdfWriter
src, outline, dst = sys.argv[1:4]
r = PdfReader(src)
w = PdfWriter(clone_from=r)
parent = None
for t in json.load(open(outline)):
    if t.get('ch'):
        parent = w.add_outline_item(f"{t['num']}  {t['title']}", t['n'] - 1)
    else:
        w.add_outline_item(t['title'], t['n'] - 1, parent=parent)
w.add_metadata({'/Title': 'Comicly — App design document', '/Subject': 'Design document for the Comicly reader (iOS, Android, Windows)', '/Creator': 'Comicly design build (HTML → Chromium)'})
w.page_mode = '/UseOutlines'
w.compress_identical_objects(remove_duplicates=True, remove_unreferenced=True)
with open(dst, 'wb') as f:
    w.write(f)
