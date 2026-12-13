#!/usr/bin/env python3
"""Synthetic test media for the emulator gate.

Main film (1200 s): video segments with cuts like the Ramayana twin —
  [0,300) d=0 | [300,600) d=-40 (40 s skipped at 300) | [600,900) d=+40 (80 s replay at 600)
  | [900,1200) d=+30 (10 s skipped at 900)
Segments are 300 s on purpose: the engine's fit window is [pos-90s, pos+150s] (240 s), so a
segment shorter than that can never be seen clean — sharp stays ~3 ("not sure") and no
correction confirms (the 150 s layout produced exactly that in the gate).
tau(v)=v+off is the story played at video position v; delay d = -off. Cues stay story-linear
in the .srt; espeak dialogue is placed at the VIDEO spans (replays play the line twice).
Music film (360 s): cut at 150 s hidden inside music [150,240).
Wrong file: another cue pattern shifted +90 s (must never be synced).
"""
import json, math, os, random, struct, subprocess, wave

OUT = os.environ.get("OUT", "out")
MEDIA = os.path.join(OUT, "media")
LINES = os.path.join(OUT, "lines")
HZ = 16000
ESPEAK_HZ = 22050
os.makedirs(MEDIA, exist_ok=True)
os.makedirs(LINES, exist_ok=True)


def story_cues(dur_ms, seed):
    r = random.Random(seed)
    out, t = [], 500
    while t < dur_ms - 1500:
        ln = 1200 + r.randrange(2000)
        if t + ln > dur_ms:
            ln = dur_ms - t
        out.append((t, t + ln))
        t += ln + 600 + r.randrange(1600)
    return out


MAIN_SEGS = [(0, 300_000, 0), (300_000, 600_000, 40_000),
             (600_000, 900_000, -40_000), (900_000, 1_200_000, -30_000)]
MAIN_DUR = 1_200_000
MUSIC_SEGS = [(0, 150_000, 0), (150_000, 360_000, 40_000)]
MUSIC_DUR = 360_000


def video_spans(cue, segs):
    spans = []
    for a, b, o in segs:
        v0, v1 = max(a, cue[0] - o), min(b, cue[1] - o)
        if v1 > v0:
            spans.append((v0, v1))
    return spans


def srt_time(ms):
    h, rem = divmod(ms, 3600000)
    m, rem = divmod(rem, 60000)
    s, mm = divmod(rem, 1000)
    return f"{h:02d}:{m:02d}:{s:02d},{mm:03d}"


def write_srt(path, cues):
    with open(path, "w", encoding="utf-8") as f:
        for i, (a, b) in enumerate(cues, 1):
            f.write(f"{i}\n{srt_time(a)} --> {srt_time(b)}\nLine {i}.\n\n")


def espeak(tag, i):
    w = os.path.join(LINES, f"{tag}_{i}.wav")
    if not os.path.exists(w):
        subprocess.run(["espeak-ng", "-w", w, "-s", "150", "-p", "45", "-a", "180", f"Line {i+1}."],
                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return w


def read_wav_16k(path):
    with wave.open(path, "rb") as w:
        rate, n = w.getframerate(), w.getnframes()
        data = list(struct.unpack(f"<{n}h", w.readframes(n)))
    if w.getnchannels() > 1:  # mix down
        ch = w.getnchannels()
        data = [sum(data[i:i + ch]) // ch for i in range(0, len(data), ch)]
    if rate != HZ:  # linear resample to 16 kHz
        data = [data[min(len(data) - 1, int(i * rate / HZ))] for i in range(len(data) * HZ // rate)]
    return data


def place(cues, spans_per_cue, dur_ms, tag, music=None):
    n = dur_ms * HZ // 1000
    buf = [0] * n
    rnd = random.Random(1)
    for idx, ((a, b), spans) in enumerate(zip(cues, spans_per_cue)):
        data = read_wav_16k(espeak(tag, idx))
        for (v0, v1) in spans:
            slot = (v1 - v0) * HZ // 1000
            off = v0 * HZ // 1000
            for i, s in enumerate(data[:slot]):  # truncate to the cue's video slot
                j = off + i
                if 0 <= j < n:
                    buf[j] += s
    if music:
        m0, m1 = music[0] * HZ // 1000, music[1] * HZ // 1000
        for j in range(m0, m1):
            t = (j - m0) / HZ
            v = 0.0
            if (t * 4) % 1 < 0.12:
                v += rnd.uniform(-0.3, 0.3)
            v += 0.25 * math.sin(2 * math.pi * 5200 * t) + 0.18 * math.sin(2 * math.pi * 6100 * t)
            buf[j] = max(-32767, min(32767, int(buf[j] + v * 9000)))
    return b"".join(struct.pack("<h", max(-32767, min(32767, s))) for s in buf)


def wav_write(path, pcm):
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(HZ)
        w.writeframes(pcm)


# ---------- main film ----------
main_cues = story_cues(1_180_000, 42)
spans = [video_spans(c, MAIN_SEGS) for c in main_cues]
wav_write(os.path.join(MEDIA, "main_speech.wav"), place(main_cues, spans, MAIN_DUR, "m"))
write_srt(os.path.join(MEDIA, "sin.srt"), main_cues)

wrong = story_cues(1_180_000, 99)
wrong = [(a + 90_000, b + 90_000) for a, b in wrong]
write_srt(os.path.join(MEDIA, "wrong.srt"), wrong)

# ---------- music film ----------
music_cues = story_cues(400_000, 44)
mspans = [video_spans(c, MUSIC_SEGS) for c in music_cues]
wav_write(os.path.join(MEDIA, "music_speech.wav"),
          place(music_cues, mspans, MUSIC_DUR, "u", music=(150_000, 240_000)))
write_srt(os.path.join(MEDIA, "music.srt"), music_cues)

gt = {
    "main": {"dur_s": 1200, "cuts_s": [300, 600, 900],
             "segs": [[a // 1000, b // 1000, -(o // 1000)] for a, b, o in MAIN_SEGS],
             "cues": [[a // 1000, b // 1000] for a, b in main_cues]},
    "music": {"dur_s": 360, "music_s": [150, 240], "cut_s": 150, "ideal_after": -40},
    "wrong": {"dur_s": 1200},
}
with open(os.path.join(OUT, "ground_truth.json"), "w") as f:
    json.dump(gt, f, indent=1)
print("wavs + srt + ground truth written", flush=True)
