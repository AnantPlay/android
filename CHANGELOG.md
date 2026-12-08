# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.29.0

### ✨ New
- **AnantPlayer can be turned off**: *Settings, Player, AnantPlayer*. Videos then stay in the site's own player, and the AnantPlayer button on the page still moves one over when you want it. In the player, *More, Use the site's player* does the same and the page carries on from the same minute.
- **Light pages**: sites open faster and use less of a weak TV's chip. Animated GIFs are skipped, background and preview clips are stopped before they download, motion effects end at once, animation drawn by script runs at a fraction of the frame rate, and very large film pictures come smaller. The video you play is never touched. On by default; *Settings, Sites, Light pages* turns it off (on a TV also Menu on a site).
- **Only what is out**: movies, series and anime that are announced but not released yet are left out of every row, list and search, the big banner on Home included.
- **Language and genre together**: the Movies and TV tabs have a row of languages and a row of genres under it, and both apply at once (Hindi and Action lists Hindi action films). The genre row starts on All.
- **Studios on the Movies tab**, under Platforms, as on Home.
- **Mature in one step**: the switch in *Settings, IPTV* is now called **Mature**, like the category it shows, and switching it on adds every 18+ channel list at once. In *Settings, Sources* those lists are one **Mature** row. Two more lists were added.
- **Erotic genre and an adult film studio**: with Mature on, the Movies and TV tabs get an **Erotic** genre chip and the Studios row shows a studio that makes mostly adult films. With it off neither shows.
- **Guide**: a new *Mature channels* section explains how to turn 18+ channels on and add your own list.

### 🐛 Fixed
- **The wrong episode played**: after one episode had played, picking another one on the site's page and pressing the AnantPlayer button started the first one again (often Season 1, Episode 1).
- **WARP would not start on some Fire TV sticks and older TVs** (Android 8 to 10 with a 32-bit system; the WARP log said "helper ended without a word: exit 159"). The helper used a system call those devices refuse.
- **Mac: the arrow keys did nothing in text boxes**. Left and Right move the cursor, Shift selects, Option jumps a word and Cmd goes to the start or end. (Needs the new Mac download.)
