#!/usr/bin/env python3
"""Poll the in-app cast server /status once a second into a CSV (wall clock evidence)."""
import json
import sys
import time
import urllib.request

out = sys.argv[1]
with open(out, "a") as f:
    f.write("wall,pos,playing\n")
    while True:
        try:
            d = json.load(urllib.request.urlopen("http://127.0.0.1:8765/status", timeout=3))
            f.write("%d,%d,%d\n" % (int(time.time() * 1000), int(d.get("pos", 0)),
                                    1 if d.get("playing") else 0))
            f.flush()
        except Exception:
            f.write("%d,,\n" % int(time.time() * 1000))
            f.flush()
        time.sleep(1)
