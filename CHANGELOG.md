# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.30.1

### ✨ New
- **18+ tab**: everything adult now lives on one hidden tab, and nowhere else (no Erotic chip on Movies or TV, no adult studio in Studios, no adult site in Home's Continue watching, no Mature card on the IPTV tab). How to show it is in the guide (*Mature channels*), not in the app.
- **Three views on the 18+ tab**: *Live and videos* (its own Continue watching and Favorites, adult sites with your own added by **+**, live TV channels, then videos in rows by kind and studio instead of by the list they came from), *Movies* and *Series* (the streaming sites in one row, adult film studios, and the Erotic list).
- **Adult TV channels that do not go stale**: about 40 adult TV channels that play from their own pages: the app opens the page for a moment and moves the stream to AnantPlayer.
- **More adult film studios**: six now, films and series.
- **Lists follow your source list**: a list your index adds to its 18+ set joins the ones you have, and a list it drops is removed with its files. The old 18+ lists whose streams mostly stopped playing are gone; new ones replace them.
- **Player**: the buffered part shows on the progress bar; the Channels strip and +/- go through the row or filtered list a channel was picked from; on a TV, 18+ videos have a Home button in the bottom row.
- **Favorites**: the **+** comes first, and a new favorite lands right next to it.

### 🐛 Fixed
- **Settings closed the app** (2.30.0) when it was opened after the background channel check had finished.
- **Settings and the IPTV tab froze for seconds** on a slow TV while the channel lists were read; they now open at once.
- **The app closed on Home or the Movies tab** when the Studios row came into view with Mature off (2.29.0).
- **A video whose link ran out** (the site's signed link expired) is picked up again from the page's next link instead of stopping; after two in a row on one site, that site plays in its own player.
- **A site's own language menu** (in its header) was taken for the video's audio languages.
- **TV: the title page** sometimes put the remote on Search instead of Watch on a slow box.
