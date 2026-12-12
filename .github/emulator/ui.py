#!/usr/bin/env python3
"""UI helpers over uiautomator dumps.

ui.py tap <xml> <text>   -> prints "x y" of the best matching node (smallest area), exit 1 if none
ui.py has <xml> <text>   -> exit 0 if the text appears in any node
ui.py sub <xml>          -> prints the on-screen test subtitle ("Line N.") or nothing
"""
import re
import sys
import xml.etree.ElementTree as ET


def nodes(path):
    tree = ET.parse(path)
    for n in tree.iter("node"):
        yield n


def bounds(n):
    m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
    if not m:
        return None
    l, t, r, b = map(int, m.groups())
    return l, t, r, b


def main():
    cmd = sys.argv[1]
    if cmd == "tap":
        path, want = sys.argv[2], sys.argv[3]
        best, best_area = None, None
        exact, exact_area = None, None
        for n in nodes(path):
            text = n.get("text") or ""
            if want not in text:
                continue
            b = bounds(n)
            if not b:
                continue
            area = (b[2] - b[0]) * (b[3] - b[1])
            if text.strip() == want or text.strip().startswith(want):   # sheet item beats a chip label
                if exact is None or area < exact_area:
                    exact, exact_area = b, area
            if best is None or area < best_area:
                best, best_area = b, area
        chosen = exact or best
        if chosen is None:
            sys.exit(1)
        l, t, r, b = chosen
        print((l + r) // 2, (t + b) // 2)
    elif cmd == "has":
        path, want = sys.argv[2], sys.argv[3]
        for n in nodes(path):
            if want in (n.get("text") or ""):
                print(n.get("text"))
                return
        sys.exit(1)
    elif cmd == "sub":
        path = sys.argv[2]
        for n in nodes(path):
            text = (n.get("text") or "").strip()
            if re.fullmatch(r"Line \d+\.?", text):
                print(text.rstrip("."))
                return
        print("", end="")


if __name__ == "__main__":
    main()
