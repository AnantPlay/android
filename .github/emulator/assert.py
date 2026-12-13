#!/usr/bin/env python3
"""Assert the emulator-gate evidence: logcat applies/fit timeline, subtitle samples vs the
ground-truth piecewise model, wrong-file and music gates. Writes results.txt, exit 0 = all
gates pass."""
import json
import os
import re
import sys
from datetime import datetime

OUT = os.environ.get("OUT", "out")
GT = json.load(open(os.path.join(OUT, "ground_truth.json")))
results = []
failed = []


def check(name, ok, detail=""):
    results.append(("PASS" if ok else "FAIL", name, detail))
    if not ok:
        failed.append(name)


def parse_ts(line):
    m = re.match(r"(\d\d)-(\d\d) (\d\d):(\d\d):(\d\d)\.(\d\d\d)", line)
    if not m:
        return None
    mo, d, h, mi, s, ms = map(int, m.groups())
    now = datetime.now()
    try:
        dt = datetime(now.year, mo, d, h, mi, s, ms)
    except ValueError:
        return None
    if dt > datetime.now().replace(microsecond=0) + __import__("datetime").timedelta(hours=1):
        return None
    return int(dt.timestamp() * 1000)


def load_logcat(tag):
    path = os.path.join(OUT, f"logcat_{tag}.txt")
    events = {"applies": [], "confirms": [], "fits": 0, "scans": 0, "errors": []}
    if not os.path.isfile(path):
        return events
    for line in open(path, errors="replace"):
        ts = parse_ts(line)
        if ts is None:
            continue
        if "map applied" in line:
            # describe() pieces: " [fromS:+offS xRATE]" — delay at video t = off of the last piece with from <= t
            pieces = [(int(m.group(1)), int(m.group(2)))
                      for m in re.finditer(r"\[(-?\d+)s:([+-]\d+)s x", line)]
            events["applies"].append({"t": ts, "pieces": pieces, "raw": line.strip()})
        elif "lined up" in line:
            events["confirms"].append({"t": ts, "raw": line.strip()})
        elif "s heard" in line:
            events["fits"] += 1
        elif "scan done" in line:
            events["scans"] += 1
        elif "can't read" in line or 'W/SubSync: fit' in line:
            events["errors"].append(line.strip())
    return events


def load_status(tag):
    path = os.path.join(OUT, f"status_{tag}.csv")
    rows = []
    if not os.path.isfile(path):
        return rows
    for i, line in enumerate(open(path)):
        if i == 0 or not line.strip():
            continue
        p = line.strip().split(",")
        if len(p) < 3 or not p[1]:
            continue
        try:
            rows.append((int(p[0]), int(p[1]), int(p[2])))
        except ValueError:
            pass
    return rows


def pos_at(status, wall_ms):
    best = None
    for w, pos, _ in status:
        if w <= wall_ms:
            best = pos
        else:
            break
    return best


def wall_at_pos(status, pos_ms):
    for w, pos, _ in status:
        if pos >= pos_ms:
            return w
    return None


def load_samples(tag):
    path = os.path.join(OUT, f"subs_{tag}.csv")
    rows = []
    if not os.path.isfile(path):
        return rows
    for line in open(path):
        p = line.strip().split(",", 2)
        if len(p) < 3:
            continue
        try:
            rows.append((int(p[0]), int(p[1]), p[2]))
        except ValueError:
            pass
    return rows


def ideal_delay(segs, pos_s):
    for a, b, d in segs:
        if a <= pos_s < b:
            return d
    return segs[-1][2]


def cue_at(cues, file_ms):
    for i, (a, b) in enumerate(cues):
        if a * 1000 <= file_ms < b * 1000:
            return i + 1          # 1-based: matches "Line N." in the srt
    return None


def applied_delay_at(applies, wall_ms, pos_s, settle_ms=3000):
    """delay the renderer had at pos_s: the map from the last apply that landed >=3 s
    before this sample, evaluated at the piece covering pos_s. None if nothing applied yet."""
    best = None
    for ap in applies:
        if ap["t"] <= wall_ms - settle_ms and ap["pieces"]:
            best = ap["pieces"]
    if best is None:
        return None
    delay = best[0][1]
    for frm, off in best:
        if frm <= pos_s:
            delay = off
    return delay


# ---------------------------------------------------------------- Pass A
main = GT["main"]
segs, cues, cuts = main["segs"], main["cues"], main["cuts_s"]
s1a = load_logcat("s1a")
st_a = load_status("s1a")
samp_a = load_samples("s1a")

check("passA_logcat_present", s1a["fits"] > 0 or s1a["scans"] > 0 or bool(s1a["applies"]),
      f"fits={s1a['fits']} scans={s1a['scans']} applies={len(s1a['applies'])}")
check("passA_subtitle_samples", len(samp_a) >= 15, f"{len(samp_a)} samples")

# correction latency per cut
latency = []
for cut in cuts:
    wall_cut = wall_at_pos(st_a, cut * 1000)
    if wall_cut is None:
        latency.append((cut, None))
        continue
    ideal_new = ideal_delay(segs, cut + 5)
    hit = None
    for ap in s1a["applies"]:
        if ap["t"] > wall_cut and ap["pieces"]:
            # the map as applied after the cut: the piece covering the new segment
            delay = ap["pieces"][0][1]
            for frm, off in ap["pieces"]:
                if frm <= cut + 5:
                    delay = off
            if abs(delay - ideal_new) <= 5:
                hit = (ap["t"] - wall_cut) / 1000.0
                break
    latency.append((cut, hit))
check("passA_all_cuts_corrected", all(h is not None for _, h in latency),
      "latency_s=" + ", ".join(f"{c}s:{'%.1fs' % h if h is not None else 'NONE'}" for c, h in latency))

# offset error + track integrity over post-settle samples. Samples inside a cut's
# correction window (cut..cut+90 s, where the old delay is legitimately still applied —
# the lab harness measured the engine's cut-correction latency at +76..78 s, so 30 s
# would count still-correcting samples as steady-state error) are counted as
# transitions and reported, but kept out of the steady-state mean.
errs, blanks, mismatches, settled, transitions = [], 0, 0, 0, 0
for wall_ms, pos_s, shown in samp_a:
    ideal = ideal_delay(segs, pos_s)
    applied = applied_delay_at(s1a["applies"], wall_ms, pos_s)
    if applied is None:
        continue                      # nothing applied yet: pre-engine samples don't count
    settled += 1
    want = cue_at(cues, pos_s * 1000 - applied * 1000)
    if want is not None:
        shown_n = None
        m = re.match(r"Line (\d+)", shown or "")
        if m:
            shown_n = int(m.group(1))
        if not shown:
            blanks += 1
        elif shown_n != want:
            mismatches += 1
    if any(c <= pos_s < c + 90 for c in cuts):
        transitions += 1
        continue
    errs.append(abs(applied - ideal))

if errs:
    mean_err = sum(errs) / len(errs)
    over1 = sum(1 for e in errs if e > 1)
    check("passA_offset_error", mean_err <= 3.0,
          f"mean|err|={mean_err:.2f}s over1s={over1}/{len(errs)} ({100*over1/len(errs):.0f}%) "
          f"max={max(errs):.1f}s settled={settled} transitions_excluded={transitions}")
else:
    check("passA_offset_error", False, "no settled samples")
check("passA_disappearing", blanks == 0, f"blanks={blanks} mismatches={mismatches} settled={settled}")
check("passA_track_matches_map", mismatches == 0, f"mismatches={mismatches}")

# ---------------------------------------------------------------- Pass B
seek_wall = 0
p = os.path.join(OUT, "seek_wall_ms.txt")
if os.path.isfile(p):
    seek_wall = int(open(p).read().strip() or 0)
s1b = load_logcat("s1b")
ideal_seek = ideal_delay(segs, 665)
def piece_delay(pieces, t):
    delay = pieces[0][1]
    for frm, off in pieces:
        if frm <= t:
            delay = off
    return delay

seek_fix = any(ap["t"] > seek_wall + 3000 and ap["pieces"]
               and abs(piece_delay(ap["pieces"], 665) - ideal_seek) <= 5
               for ap in s1b["applies"]) if seek_wall else False
check("passB_seek_refit", seek_fix,
      f"applies_after_seek={sum(1 for a in s1b['applies'] if a['t'] > seek_wall + 3000)} "
      f"ideal@660s={ideal_seek}")

# ---------------------------------------------------------------- S3 wrong file
s3 = load_logcat("s3")
check("S3_no_confirms", len(s3["confirms"]) == 0, f"confirms={len(s3['confirms'])}")
check("S3_no_applies", len(s3["applies"]) == 0, f"applies={len(s3['applies'])}")

# ---------------------------------------------------------------- S4 music
s4 = load_logcat("s4")
st4 = load_status("s4")
music = GT["music"]
in_music = []
for ap in s4["applies"]:
    pos = pos_at(st4, ap["t"])
    if pos is not None and music["music_s"][0] * 1000 <= pos <= music["music_s"][1] * 1000:
        in_music.append((ap["t"], pos / 1000))
check("S4_no_applies_during_music", not in_music,
      f"total_applies={len(s4['applies'])} in_music={in_music}")

# ---------------------------------------------------------------- addon + evidence
server_log = os.path.join(OUT, "server.log")
addon_hit = False
if os.path.isfile(server_log):
    addon_hit = any("/addon/subtitles/" in l for l in open(server_log, errors="replace"))
check("addon_query_logged", addon_hit, "GET /addon/subtitles/ seen in server.log")

need_files = ["smoke_home.png", "title_page.png", "settings_final.png", "ask_s1a.png",
              "s1b_land.png", "s1b_port.png", "s1b_seek.png", "s1a_t180.png"]
missing = [f for f in need_files if not os.path.isfile(os.path.join(OUT, f))]
check("screenshots_present", not missing, f"missing={missing}")

# rotation must have actually changed orientation (evidence file from run_tests.sh)
rot = os.path.join(OUT, "rotation_evidence.txt")
if os.path.isfile(rot):
    txt = open(rot, errors="replace").read()
    check("rotation_changes_orientation",
          "portrait" in txt and "landscape" in txt, txt.strip())
else:
    check("rotation_changes_orientation", False, "rotation_evidence.txt missing")

summary = os.path.join(OUT, "run_summary.txt")
if os.path.isfile(summary):
    for line in open(summary):
        if line.startswith("FAILED:"):
            check("bash_" + line.split(":", 1)[1].strip(), False, "from run_tests.sh")
    bash_fail = sum(1 for l in open(summary) if l.startswith("FAILED:"))
    check("run_tests_all_green", bash_fail == 0, f"{bash_fail} bash-level failures")
else:
    check("run_tests_all_green", False, "run_summary.txt missing")

with open(os.path.join(OUT, "results.txt"), "w") as f:
    f.write("EMULATOR GATE RESULTS\n")
    f.write("=" * 60 + "\n")
    for status, name, detail in results:
        f.write(f"{status:5}  {name:34} {detail}\n")
    f.write("=" * 60 + "\n")
    f.write("OVERALL: " + ("PASS" if not failed else "FAIL " + ",".join(failed)) + "\n")

for status, name, detail in results:
    print(f"{status:5}  {name:34} {detail}")
print("OVERALL:", "PASS" if not failed else "FAIL")
sys.exit(0 if not failed else 1)
