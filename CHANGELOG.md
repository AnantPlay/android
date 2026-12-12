# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.32.0

### ✨ New
- **A lighter Home**: after Live now and your own rows (Continue watching, Favorites, My list) come one New row each for films and series (the one the Movies and TV tabs open on, in your language), new anime and new for kids, then studios and platforms as one line of small chips, then the other sites. More on a row opens the Movies, TV or Anime tab. Other languages read "Arabic Sites" and so on.
- **More rows for every pick**: on Movies and TV, every language and genre, alone or together (Hindi and Comedy), now has New, Popular, Top rated and Classics (the most watched from before 2000) above the full list. A row with nothing in it stays hidden.
- **Top rated and Classics on the Anime tab**: New, Top rated and Classics above Popular.
- **Lighter on 1 GB TVs**: on a box with little memory, pictures are smaller and fewer (rows of 8), and title pages leave out the cast row, the big picture and the extra rows. Home leaves out its rotating picture and the studios, kids and anime rows. Screens you leave let go of their pictures. It turns on by itself.
- **Site fixes without an update**: the scripts that drive sites (finding servers, languages and episodes, remote navigation) are now downloaded at start and every 6 hours, so a fix for a site reaches you without a new app version. The first start needs internet.

### 🔧 Changed
- **WARP connects faster**: it tries every address at once instead of one after another (about 9 seconds at worst instead of almost a minute), and a page waits at most 8 seconds for it.
- **Download speed while buffering** updates twice a second.
- **The ad block list** takes a fraction of the memory it did and is downloaded on first start.

### 🐛 Fixed
- **Anime New and Popular on Home** showed the same shows.
- **The language button** showed "1." for a site's numbered languages ("1. Hindi"); it shows HIN.
- **Quality on some sites** listed the player's speeds and skip times.
- **A genre's full list on Movies** (with All languages) began with the same films as its New row; it now starts with the most watched.
