# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.27.3

### ✨ New
- **Real full screen on Mac**: the player's full screen button fills the whole screen (no title bar, no Dock). Press it again, or leave the player, to go back. Needs the new AnantPlay for Mac download.
- **Sites that make you prove you are human come last**: a site whose page or player shows Cloudflare's "verify you are human" check moves to the end of a title's list of sites. The app also learns it when a site shows that check.
- **Rows load as you get to them**: on every tab a row asks for its titles only when it comes near the screen, so a tab opens faster and uses less data. The IPTV tab adds its few hundred country and category cards a batch at a time as you scroll, so it no longer stalls when you open it or come back to it.
- **A message when the connection is gone**: if WARP cannot connect, or the internet is down, a message says so and asks you to check it and restart the app.

### 🐛 Fixed
- **Continue watching only shows what you watched**: a title is added once its video starts playing. A page that did not load ("Webpage not available") or that you only looked at no longer shows up.
- **One card per title**: watching the same title on another site moves its card there and keeps your place. Shows whose pages write the episode as "S1:E2" no longer get a card per episode.
- **Sub / Dub only lists languages**: a player's quality list (1080p, 720p, Auto) no longer shows up as Sub / Dub on movies.
- **Movies a site plays as a plain video file now go to AnantPlayer**: they stayed on "Starting the video…".
- **Mac: the picture stayed grey from the second video on**: the site's page was left on screen over it. Needs the new AnantPlay for Mac download.

