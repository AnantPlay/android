# Changelog

Only the current version is kept here: each `vX.Y.Z` tag publishes the TV and Android APKs, and this section becomes the release notes.

## 2.27.2

### ✨ New
- **Mac and Windows get the TV layout**: the big-screen Home, rows and title pages, used with the mouse. Web pages keep the round Home button, and the player's rotate button (it turned the window tall) is gone there.
- **The sites that work come first.** A title's list of sites starts with the ones checked to play in AnantPlayer, with their servers and languages; then the ones that open the episode's own page, then the title's page, then the rest. 4K sites first within each.
- **Title links checked for the 4K sites**: they open the page that starts playing, not a trailer page, at the sites' current addresses, and six more sites have them. This part reaches every version of the app through Sources.
- **More like this in the player** shows the same titles as the title page's row.

### 🐛 Fixed
- **Servers and languages from many more sites.** *Servers* now finds the server lists and the audio languages (dubs) in more players: dropdowns, settings menus, menus inside the player, and lists with badges or ping times, read as clean names with no repeats.
- **Finding the servers no longer leaves the player** for a site's own Settings page.
- **Picking an episode on a site's page** works on more sites: it waits for the season to switch, finds custom season menus, and opens episodes hidden as spoilers.
- **Play no longer starts another title**: a site that kept its home page under the player could have its featured title pressed instead.
- **A site's page no longer goes blank** after its announcement box is closed.

