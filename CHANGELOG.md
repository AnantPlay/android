# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.31.0

### ✨ New
- **Watch on, by kind**: a title's sites sit under chips: *Best* (the sites that open this title's own page, and your favorites), then one per kind of site (all-in-one, one server, many servers, free with ads, archives...). Each site shows under one chip only, 10 at a time with **More** for the next 10, on compact cards.
- **Full addresses on site cards**: the site's own address instead of its list name, so a site and its new address tell apart; a long one shrinks to fit. A `*` after it means the site has mirrors: hold OK on it to open one. On a title page, a mirror opens the title there, not its front page.
- **One press plays**: OK (or a tap) on a site on a title page plays it, on a TV as on a phone, for series too; the site is remembered for Watch and the episodes.
- **New and Popular on All**: the Movies and TV tabs with the All chip have a New row and a Popular row (the most watched of every language), then the full list, like a language's page.
- **App links**: `anantplay://` links open any tab or page from other apps, launchers or a computer (for example `anantplay://movies?lang=Hindi`, `anantplay://title/movie/tt1375666`, `anantplay://search?q=batman`, `anantplay://sites/Movies`).

### 🔧 Changed
- **AnantPlayer off now means off**: the site works on its own, as in a browser: no AnantPlayer button on the page, and the app no longer types the title, presses Play or picks episodes for you.
- **Player on a phone**: the Quality button is back in the button row.

### 🐛 Fixed
- **The IPTV tab kept redrawing** (and lagged) when no channel list was added.
- **TV: the focused Watch button** lost its left edge.
- **A title opened by its link alone** had no name.
