#!/usr/bin/env python3
"""A very small Komga for UI tests: fake-komga.py [port]. One library, one series of three books with three pages each, at
127.0.0.1. Signs in with reader / secret or the API key "test-key". It answers what core/comicly-core/src/source/komga.rs
asks for and no more; the core is tested against a real Komga (a_real_komga in servers.rs).
"""
import base64
import json
import re
import struct
import sys
import zlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

BOOKS = [{"id": f"B{n}", "name": f"The Paper Lantern {n:03}", "created": "2027-01-02T18:38:10Z",
          "metadata": {"title": f"Night {n}", "numberSort": n}, "media": {"pagesCount": 3}, "readProgress": None} for n in (1, 2, 3)]
SERIES = {"id": "S1", "libraryId": "L1", "name": "The Paper Lantern",
          "metadata": {"title": "The Paper Lantern", "status": "ONGOING", "readingDirection": "RIGHT_TO_LEFT", "language": "en", "genres": ["fantasy"]},
          "booksMetadata": {"authors": [{"name": "Mika Example", "role": "writer"}], "summary": "A made-up series for tests."}}


def picture(shade, size=(300, 450)):
    chunk = lambda kind, data: struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data))
    rows = (b"\0" + bytes((shade, 120, 255 - shade)) * size[0]) * size[1]
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">IIBBBBB", *size, 8, 2, 0, 0, 0)) + chunk(b"IDAT", zlib.compress(rows)) + chunk(b"IEND", b"")


class Komga(BaseHTTPRequestHandler):
    def answer(self, status, body=b"", kind="application/json"):
        data = body if isinstance(body, bytes) else json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def handle_any(self):
        asked = json.loads(self.rfile.read(int(self.headers.get("Content-Length") or 0)) or b"{}")
        basic = "Basic " + base64.b64encode(b"reader:secret").decode()
        if self.headers.get("X-API-Key") != "test-key" and self.headers.get("Authorization") != basic:
            return self.answer(401, {"message": "Unauthorized"})
        path = self.path.split("?")[0].removeprefix("/api/")
        content = lambda items: self.answer(200, {"content": items, "last": True})
        if path == "v2/users/me":
            return self.answer(200, {"id": "U1", "email": "reader"})
        if path == "v1/libraries":
            return self.answer(200, [{"id": "L1", "name": "Paper Shelf"}])
        if path == "v1/series/list":
            return content([SERIES] if asked.get("fullTextSearch", "").lower() in SERIES["name"].lower() else [])
        if path == "v1/series/S1":
            return self.answer(200, SERIES)
        if path == "v1/books/list":
            return content(BOOKS)
        if path == "v1/series/S1/thumbnail":
            return self.answer(200, picture(200), "image/png")
        book = re.fullmatch(r"v1/books/B([123])/(pages|pages/([123])|read-progress)", path)
        if not book:
            return self.answer(404)
        if book[2] == "pages":
            return self.answer(200, [{"number": n, "mediaType": "image/png"} for n in (1, 2, 3)])
        if book[3]:
            return self.answer(200, picture(60 * int(book[3]), (600, 900)), "image/png")
        page = asked.get("page", 3)
        BOOKS[int(book[1]) - 1]["readProgress"] = None if self.command == "DELETE" else {"page": page, "completed": bool(asked.get("completed"))}
        return self.answer(204)

    do_GET = do_POST = do_PATCH = do_DELETE = handle_any

    def log_message(self, *_):
        pass


if __name__ == "__main__":
    ThreadingHTTPServer(("127.0.0.1", int(sys.argv[1]) if len(sys.argv) > 1 else 25600), Komga).serve_forever()
