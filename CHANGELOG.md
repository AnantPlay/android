# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.27.0

### ✨ New
- **Titles, lists and search from AIOMetadata.** Movies, series, anime and the streaming services' lists now come from AIOMetadata, through the app's own public setup: sharper pictures, the title's logo, the cast with photos, and the age rating for your country. *Settings, AIOMetadata* takes your own AIOMetadata link instead (its catalogs then show on Home too); leave it empty for the app's own.
- **Age rating under every poster**, beside the IMDb stars ("2026 ★ 7.4 U/A 13+").
- **Lists that keep going.** A row's *More* opens a grid that loads more as you scroll: the streaming services' Popular and genre rows, a studio's or brand's Movies and Series (up to 1,000 each), and your own AIOMetadata rows.
- **Who is in it.** A title page shows the cast with photos; pick one to see their films.
- **More like this.** A title page ends with similar titles, more of its genre, the lead actor's films, and what is new from its country.
- **Home shows what is new in your country**: the Movies and TV rows for your country are the newest releases in its languages.
- **Popular is what is watched this week**, so it no longer looks like New.
- **Right click on a PC** (AnantPlay for Windows and Mac) opens a card's options, the same as holding OK.

### 🐛 Fixed
- **WARP: "helper exited" on some TVs and Fire TV sticks.** The WARP helper stopped at once on devices that start it without an open input. It now keeps running there, and if it ever stops early the WARP log says how (exit code and device type). ([#20](https://github.com/AnantPlay/android/issues/20))
- **A site's own subtitles that its player had not loaded yet.** Many site players fetch a subtitle file only once you turn captions on in them, so AnantPlayer never saw it. It now finds the page's subtitle tracks and the files in its player settings, with their names ("English", "Arabic"), and *Auto subtitles* picks yours. ([#37](https://github.com/AnantPlay/android/issues/37))
- **Sources: a link that is no index can no longer be added.** *Add an index by link* now checks it first: a link that is not a web address, or has no list of sources, stays in the box with what is wrong. ([#38](https://github.com/AnantPlay/android/issues/38))
- **Continue watching no longer fills with live matches and channels.** Live sports and live TV are left out, also the ones saved before.
- **A TV channel that stops no longer closes the player.** When a channel's link runs out mid-play, the player opens it again by itself ("Reconnecting… 1 of 5"), waiting a little longer each time; a channel that is refused from the start still says so at once, now with the server's answer ("Channel is offline (HTTP 451)").
- **IPTV categories merged** into the ones people look for: Kids takes in Animation and Family, Entertainment takes in General and Comedy, News, Documentary and Lifestyle likewise, also for channels already in Continue watching.
- **A movie's page keeps its grid of sites**, now with the cast above it.
- **A grid that keeps loading opens with the remote on its first poster.**
