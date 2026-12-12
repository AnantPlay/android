# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.32.0

### ✨ New
- **Subtitles re-sync mid-film, on their own**: the auto-sync engine now checks every second and looks ahead of the playhead, so a subtitle file made for another cut of the film (a CAM print, a recap, missing scenes) is corrected within seconds of the mismatch showing — not minutes later, and without restarting the subtitles.
- **A correction is a map, not one number**: the engine keeps a piecewise map of file time to video time, so different scenes can be off by different amounts (+40 s here, −40 s there) and each is corrected where it happens. The map is applied to the renderer on every frame: the picture keeps playing, the selected track stays selected, and the subtitle never blanks out to re-sync.
- **A lighter Home**: after Live now and your own rows (Continue watching, Favorites, My list) come one New row each for films and series (the one the Movies and TV tabs open on, in your language), new anime and new for kids, then studios and platforms as one line of small chips, then the other sites. More on a row opens the Movies, TV or Anime tab. Other languages read "Arabic Sites" and so on.
- **More rows for every pick**: on Movies and TV, every language and genre, alone or together (Hindi and Comedy), now has New, Popular, Top rated and Classics (the most watched from before 2000) above the full list. A row with nothing in it stays hidden.
- **Top rated and Classics on the Anime tab**: New, Top rated and Classics above Popular.
- **Lighter on 1 GB TVs**: on a box with little memory, pictures are smaller and fewer (rows of 8), and title pages leave out the cast row, the big picture and the extra rows. Home leaves out its rotating picture and the studios, kids and anime rows. Screens you leave let go of their pictures. It turns on by itself.
- **Site fixes without an update**: the scripts that drive sites (finding servers, languages and episodes, remote navigation) are now downloaded at start and every 6 hours, so a fix for a site reaches you without a new app version. The first start needs internet.

### 🔧 Changed
- **Safer by default**: two agreeing checks (or both halves of what was heard) before any change, at most one change every 3 seconds, no corrections invented from music or silence, and an honest "not sure" instead of a guess. A wrong-movie file is still never applied.
- **Manual Timing still works** on top of the automatic correction, and the remembered timing now stores the map and is re-checked against fresh evidence instead of being trusted forever.
- **The frame-rate path is unchanged**: a file made for another frame rate still goes through the one-time stretch, as before.
- **x86_64 emulators are supported**: the WARP helper is now also built for x86_64, so the app installs and runs on x86_64 Android emulators (previously ARM-only).
- **WARP connects faster**: it tries every address at once instead of one after another (about 9 seconds at worst instead of almost a minute), and a page waits at most 8 seconds for it.
- **Download speed while buffering** updates twice a second.
- **The ad block list** takes a fraction of the memory it did and is downloaded on first start.

### 🐛 Fixed
- **A remembered offset used to be re-applied forever** after the film itself changed; it is now re-validated on fresh evidence.
- **The sync check used to back off** for up to two minutes after an unsure answer; the watch now continues every second.
- **Anime New and Popular on Home** showed the same shows.
- **The language button** showed "1." for a site's numbered languages ("1. Hindi"); it shows HIN.
- **Quality on some sites** listed the player's speeds and skip times.
- **A genre's full list on Movies** (with All languages) began with the same films as its New row; it now starts with the most watched.
