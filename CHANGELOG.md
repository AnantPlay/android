# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.32.0

### ✨ New
- **Subtitles re-sync mid-film, on their own**: the auto-sync engine now checks every second and looks ahead of the playhead, so a subtitle file made for another cut of the film (a CAM print, a recap, missing scenes) is corrected within seconds of the mismatch showing — not minutes later, and without restarting the subtitles.
- **A correction is a map, not one number**: the engine keeps a piecewise map of file time to video time, so different scenes can be off by different amounts (+40 s here, −40 s there) and each is corrected where it happens. The map is applied to the renderer on every frame: the picture keeps playing, the selected track stays selected, and the subtitle never blanks out to re-sync.

### 🔧 Changed
- **Safer by default**: two agreeing checks (or both halves of what was heard) before any change, at most one change every 3 seconds, no corrections invented from music or silence, and an honest "not sure" instead of a guess. A wrong-movie file is still never applied.
- **Manual Timing still works** on top of the automatic correction, and the remembered timing now stores the map and is re-checked against fresh evidence instead of being trusted forever.
- **The frame-rate path is unchanged**: a file made for another frame rate still goes through the one-time stretch, as before.
- **x86_64 emulators are supported**: the WARP helper is now also built for x86_64, so the app installs and runs on x86_64 Android emulators (previously ARM-only).

### 🐛 Fixed
- **A remembered offset used to be re-applied forever** after the film itself changed; it is now re-validated on fresh evidence.
- **The sync check used to back off** for up to two minutes after an unsure answer; the watch now continues every second.
