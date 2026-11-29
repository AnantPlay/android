# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.26.0

### ✨ New
- **Live sports.** Home now starts with a *Live now* row, and the Sports tab lists what is on and what starts in the next 12 hours, with the teams' badges. Pick an event, then the site to watch it on. Your country's sports come first, then the biggest games. The list is the new *Sports events* source: it is added by itself if you use the AnantPlay index (remove it any time in *Settings, Sources*), it is rebuilt every 30 minutes and the app looks for a new one every 15.
- **Sports channels.** The Sports tab has a row of the sports channels in your playlists: the ones you watched first, then your country's.
- **Subtitle language.** *Settings, Player, Auto subtitles* is now a list: Off, or the language every video starts with. A site's own subtitle file is picked too when its name says the language. ([#37](https://github.com/AnantPlay/android/issues/37))

### 🐛 Fixed
- **Live sports streams that stopped with "container malformed".** Some sports sites keep their video as pictures on an image host. AnantPlayer now unpacks them, so those streams (CricHD and others) play.
- **A stream only its own site can play no longer leaves a paused page.** When AnantPlayer cannot play a stream ("bad HTTP status"), the site's own player carries on by itself, and that stream is left to the site from then on.
- **Sources: a dead index link showed its error again and again.** It is tried once, then waits for you, and every added index now says *Remove* beside it. ([#38](https://github.com/AnantPlay/android/issues/38))
