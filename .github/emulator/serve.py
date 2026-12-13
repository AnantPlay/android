#!/usr/bin/env python3
"""Single test server: synthetic media (with HTTP Range) + a Stremio subtitle addon mock.

The addon answers with lang "si" (Sinhala) so the app's own request path —
Subs.find -> GET {base}/subtitles/movie/{imdb}.json -> pick first osCode match — is what
delivers the file. Every request is logged for evidence.
"""
import json
import os
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

MEDIA = os.path.join(os.environ.get("OUT", "out"), "media")
LOG = os.path.join(os.environ.get("OUT", "out"), "server.log")
ADDON_BASE = "http://10.0.2.2:8099/addon"
TYPES = {".m3u8": "application/vnd.apple.mpegurl", ".ts": "video/mp2t",
         ".mp4": "video/mp4", ".srt": "application/x-subrip", ".json": "application/json"}


class H(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        with open(LOG, "a") as f:
            f.write("%d %s\n" % (int(time.time()), fmt % args))

    def _file(self, path, head=False):
        if not os.path.isfile(path):
            self.send_error(404)
            return
        size = os.path.getsize(path)
        ext = os.path.splitext(path)[1].lower()
        ctype = TYPES.get(ext, "application/octet-stream")
        rng = self.headers.get("Range")
        if rng:
            spec = rng.split("=", 1)[1].split(",")[0]
            if spec.startswith("-"):                      # suffix: last N bytes
                start = max(0, size - int(spec[1:]))
                end = size - 1
            else:
                a, sep, b = spec.partition("-")
                start = int(a)
                end = int(b) if (sep and b) else size - 1
            end = min(end, size - 1)
            if start > end:
                self.send_error(416)
                return
            self.send_response(206)
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
            length = end - start + 1
        else:
            start, length = 0, size
            self.send_response(200)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(length))
        self.send_header("Accept-Ranges", "bytes")
        self.end_headers()
        if head:
            return
        with open(path, "rb") as f:
            f.seek(start)
            left = length
            while left > 0:
                chunk = f.read(min(65536, left))
                if not chunk:
                    break
                self.wfile.write(chunk)
                left -= len(chunk)

    def _json(self, obj, code=200):
        body = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def do_HEAD(self):
        self.do_GET(head=True)

    def do_GET(self, head=False):
        u = urlparse(self.path)
        if u.path.startswith("/media/"):
            self._file(os.path.join(MEDIA, os.path.basename(u.path)), head)
        elif u.path == "/addon/manifest.json":
            self._json({"id": "ci.test.addon", "version": "1.0.0", "name": "CI test addon",
                        "resources": ["subtitles"], "types": ["movie"]})
        elif u.path.startswith("/addon/subtitles/"):
            # whatever imdb is asked for, answer with the CI film's file, in Sinhala
            self._json({"subtitles": [{"lang": "si",
                                       "url": ADDON_BASE.replace("/addon", "") + "/media/sin.srt",
                                       "subtitleFileName": "CI-test-film.srt"}]})
        else:
            self.send_error(404)

    def do_POST(self):
        self.do_GET()


def main():
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8099
    ThreadingHTTPServer(("0.0.0.0", port), H).serve_forever()


if __name__ == "__main__":
    main()
