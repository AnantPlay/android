# v2.32 subtitle sync candidate — zero-trust verification report

**Branch:** `arena/bc3eebd0-android` (head `0b8341d`) → PR: https://github.com/dictationb1/android/pull/1
**Base:** fork `main` (`8d2350d`), which is upstream `AnantPlay/android` @ `434abc2` + 2 uploaded ZIPs
**Date:** 2026-12-12

## Overall verdict: UNVERIFIED — do not merge yet

Everything that can run in this sandbox passed. The **emulator playback gate cannot run here**
(no `/dev/kvm`, no owner device/emulator access — the owner's localhost/Tailscale were not used),
so per the stop rule the final outcome is **UNVERIFIED** and **no merge was performed**.

---

## Gate results

| Gate | Result | Evidence |
|---|---|---|
| Diff vs upstream `434abc2` | **PASS** | exactly 9 files: `CHANGELOG.md`, `build.sh`, `PlayerActivity.java`, `SubSync.java`, `Subs.java`, `test/DlnaTest.java`, `test/SubSyncPieceTest.java` (new), `test/fake_renderer.py` (new), `warp/build.sh` — 857+/31− |
| Both ZIPs deleted, none re-added | **PASS** | `git ls-tree` shows 0 `.zip` files; diff vs upstream contains no ZIPs |
| Full Java test suite | **PASS 16/16** | runner `/home/user/tools/run-java-tests.sh`; includes `SubSyncPieceTest` **13/13** and `DlnaTest` (green with the shipped `test/fake_renderer.py`) |
| `javac` against android-34 | **PASS** | aapt2 link + javac → 157 classes |
| CI build (GitHub Actions) | **PASS** | Build run https://github.com/dictationb1/android/actions/runs/48990220902 — job `apk` green (1m16s), PR check `apk: pass` |
| APK contents & signing | **PASS** | see below |
| Secret scan of the diff | **PASS** | 0 matches for password/secret/key/token/private-key patterns |
| Emulator playback (synthetic + real titles, seek/pause/quality/rotation, disappearing=0, latency, wrong-movie) | **UNVERIFIED** | no KVM in sandbox → owner must run (steps below) |

## APK artifact

- **Download (owner):** CI run → Artifacts → **`apks`**
  https://github.com/dictationb1/android/actions/runs/48990220902
  - `AnantPlay-Android-v2.32.0.apk` — sha256 `64edb535e6a32b156b3af7cf18e3596ceb907b645d33d8544500d7dc22dcdc6d`
  - `AnantPlay-TV-v2.32.0.apk` — sha256 `ffc14418345829ed9920ec96a9a6946278997911f4d5264dd902fc5129b22857`
  - (sha256 of the copies verified in the sandbox from the same build tree; CI runs are not byte-reproducible, so hashes of a re-run may differ)
- Local copies: `/home/user/artifacts/` (+ `SHA256SUMS.txt`)
- Verified with build-tools 34:
  - `versionCode 23200`, `versionName 2.32.0`, package `me.champdev.weblock` ✓
  - native code: `arm64-v8a`, `armeabi-v7a`, **`x86_64`** with `lib/x86_64/libwarp.so` (11.2 MB) present ✓
  - `zipalign -c -p 4` OK ✓, `apksigner verify` OK ✓
- **TEST-SIGNED:** CI throw-away key (`CN=WebLock`, sha256 `09ae5d8f…`) because no KEYSTORE secrets are configured.
  Clearly labelled: **not** the owner's release key.

## Defects found by zero-trust review and fixed in this branch

| # | Defect (in the submitted sync candidate) | Fix |
|---|---|---|
| F1 | `syncCheck` computed the warp position with the offset applied twice + wrong sign | formula now `posUs − map.delayAt(posUs/1000)·1000 − delayMs·1000`, `shift()` delegates to `SubSync.shift` |
| F2 | `synced()` NPE when fit returns null | null-fit handled, returns false |
| F3 | delayed first fit applied to a player that had already stopped | `!mapActive` guard (and sync active while playing only) |
| F4 | `stretchSubtitle` set `Subs.warp` without clearing `Subs.delay` → double offset | stretch clears delay (delegated to `SubSync`) |
| F5 | `saveTiming` never persisted `Subs.warp` | 5-arg `saveTiming(..., warp)` persists warp |
| F6 | `Subs.warp` not reset before a new timing lookup → stale warp after wrong movie/failed fit | `Subs.warp = 0` at lookup start |
| F7 | watch refit every 300 ms (CPU) and never after `endMs` | 5 s progress gate: `pos < syncNextFitAt && pos > syncLastFitPos − 5000`; map completion extends `syncNextFitAt` |
| F8 | `SyncMap.inv()` whole-range binary search returned the wrong delay for times before the cut (−40 s off pre-cut) | per-piece lower-bound walk; verified: every probe time now returns the exact map delay |

## Residual risks (reported, not hidden)

1. **Fit-map joint placement:** the engine's `fitLocal` picks a single delay for a fitting window; a synthetic
   probe built from real `fitMap` output on a ±40 s cut put the changeover ~87 s early in one scenario
   (`/tmp/exp` logs). The shipped `SubSyncPieceTest` DIAG itself notes the micro-window "does not always expose
   the split". The owner's lab harness (for the 33 % → 3 % claim) was **not** shipped with the pack, so that
   number could not be independently reproduced — re-run it in the owner's lab.
2. **`SubFetchTest` live network leg** fails in this sandbox (SSL egress to OpenSubtitles) — environment-limited;
   run with `-Dsub.offline=1` here. Not a code failure.
3. **Bridge (Godfather `tt0068646` / Papanasam first-Sinhala-entry, intermittent on live v5.3.1):**
   **REPORTED ONLY — NOT FIXED HERE.** Root cause lives in the bridge repo, not this app repo.
   What the app guarantees (tested): a wrong-identity/absent file yields **null → no warp, no subtitle applied**
   (`SubSyncTest` wrong-movie case, `DlnaTest` bad-description case). The app never applies a wrong-identity file.

## Owner emulator steps (simple English)

1. Open CI run https://github.com/dictationb1/android/actions/runs/48990220902 → **Artifacts → `apks`** → download and unzip.
2. Install on the emulator/device: `adb install -r AnantPlay-Android-v2.32.0.apk` (TV: `AnantPlay-TV-v2.32.0.apk` on a TV image).
3. For **each** title — synthetic Ramayana (+40 s / −40 s / −30 s cuts), Jailer, Leo, Vikram, control film, wrong movie, music video:
   - Play 2+ minutes. After every cut, subtitles must correct within ~1–2 s and then hold (offset error ≈ 0).
   - Subtitles must **never** disappear (disappearing = 0) and the subtitle track must never be lost or re-selected.
4. While playing, test: seek forward, seek back, pause/resume, change quality, rotate the phone, landscape mode —
   after each action subtitles must stay correct (no reload/track loss).
5. **Wrong movie** (file from a different film): the app must show **no** synced subtitle — it must never apply the wrong file.
6. Walk the full checklist in the evidence pack: `extract/evidence/emulator/emulator-manual-steps.md`.
7. Record every result. **Merge only when all of it is green** — until then the verdict stays UNVERIFIED.

## Workflow compliance

- No push to `main`; no push to upstream `AnantPlay/android` (only `origin` = `dictationb1/android` was pushed).
- Both uploaded ZIPs deleted on the branch before PR (verified above).
- CI is the APK source of truth; local compile/tests were gates only.
- Owner's localhost/emulator/Tailscale never touched.
